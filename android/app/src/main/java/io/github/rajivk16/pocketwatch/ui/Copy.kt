package io.github.rajivk16.pocketwatch.ui

import android.content.Context
import android.text.format.DateFormat
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.core.Format
import io.github.rajivk16.pocketwatch.ui.state.Status
import io.github.rajivk16.pocketwatch.ui.state.StatusKind
import java.util.Date

/**
 * The words shared by several screens: status stamps, "4 min ago", wall-clock times. Every word is a string
 * resource; this only picks and fills them.
 */
object Copy {
    private const val JUST_NOW_MS = 10_000L

    /**
     * [text] with every figure bound to its unit (a no-break space in "242 procs") and slashes inside units joined
     * ("KB/s"), so a line breaks only between facts, never between a number and what it counts (DESIGN-v4).
     */
    fun unbreak(text: CharSequence?): String? = text?.toString()
        ?.replace(FIGURE_SPACE, "$1$NBSP$2")
        ?.replace("/", "$JOIN/$JOIN")

    private val NBSP = 0x00A0.toChar()
    private val JOIN = 0x2060.toChar()
    private val FIGURE_SPACE = Regex("""([0-9%]) (\S)""")

    /** "just now" or "4 min ago". */
    fun ago(ctx: Context, ms: Long): String =
        if (ms < JUST_NOW_MS) ctx.getString(R.string.just_now) else ctx.getString(R.string.ago, Format.age(ms))

    /** A wall-clock time in the phone's format ("12:04" or "12:04 PM"). */
    fun clock(ctx: Context, epochMs: Long): String = DateFormat.getTimeFormat(ctx).format(Date(epochMs))

    /** The words of the status stamp for [s]. */
    fun stamp(ctx: Context, s: Status): String {
        val since = s.sinceLiveMs
        return when (s.kind) {
            StatusKind.LIVE -> ctx.getString(if (s.remote) R.string.stamp_live_remote else R.string.stamp_live)
            StatusKind.CONNECTING -> ctx.getString(R.string.stamp_connecting)
            StatusKind.STALE -> since?.let { ctx.getString(R.string.stamp_stale, Format.age(it)) } ?: ctx.getString(R.string.stamp_asleep)
            StatusKind.OFF_WIFI -> ctx.getString(R.string.stamp_off_wifi)
            StatusKind.ASLEEP -> since?.let { ctx.getString(R.string.stamp_asleep_seen, Format.age(it)) } ?: ctx.getString(R.string.stamp_asleep)
            StatusKind.REPAIR -> ctx.getString(R.string.stamp_repair)
            StatusKind.LOCKED -> ctx.getString(R.string.stamp_locked)
            StatusKind.UNPAIRED -> ctx.getString(R.string.stamp_unpaired)
        }
    }

    /** What TalkBack says for the status ("Laptop is live", "Last seen 4 minutes ago"). */
    fun spokenStatus(ctx: Context, s: Status): String = when (s.kind) {
        StatusKind.LIVE -> ctx.getString(if (s.remote) R.string.a11y_status_live_remote else R.string.a11y_status_live)
        StatusKind.STALE, StatusKind.ASLEEP -> s.sinceLiveMs?.let { ctx.getString(R.string.a11y_status_seen, ago(ctx, it)) }
            ?: ctx.getString(R.string.a11y_status_asleep)
        else -> stamp(ctx, s)
    }
}
