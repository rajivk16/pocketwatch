package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.LaptopView
import io.github.rajivk16.pocketwatch.model.LaptopState

/** The one status every screen stamps, reduced from [LaptopState] plus how old the last reading is. */
enum class StatusKind {
    /** Fresh readings, a second or two old. */
    LIVE,

    /** Paired (or back on Wi-Fi) and waiting for the first answer. */
    CONNECTING,

    /** The laptop missed a few polls; the numbers shown are its last ones. */
    STALE,

    /** The phone is off Wi-Fi, so the laptop is not looked for. */
    OFF_WIFI,

    /** The laptop has not answered for a while: asleep, shut, or somewhere else. */
    ASLEEP,

    /** The laptop refused this phone, or presents another certificate: pair again. */
    REPAIR,

    /** Too many failed attempts; the laptop unlocks by itself in a minute. */
    LOCKED,

    /** No laptop paired. */
    UNPAIRED,
}

/**
 * A status with the age of the last live reading, when known. [remote] is true while [StatusKind.LIVE] comes
 * through the laptop's alternate (Tailscale) address: the stamp says "Live · remote".
 */
data class Status(val kind: StatusKind, val sinceLiveMs: Long?, val remote: Boolean = false) {
    /** True when numbers may be printed in full ink; anything else prints them muted over ghost plates. */
    val fresh: Boolean get() = kind == StatusKind.LIVE

    /** True when the stamp is struck in red (trouble or staleness), false for cream. */
    val alarm: Boolean get() = kind in ALARM

    private companion object {
        val ALARM = setOf(StatusKind.STALE, StatusKind.ASLEEP, StatusKind.REPAIR, StatusKind.LOCKED, StatusKind.OFF_WIFI)
    }
}

/** Pure mapping from the repository's view to the [Status] the stamps show. */
object Statuses {
    /** A live reading older than this is no longer called live (the poller stopped, e.g. the service ended). */
    const val LIVE_FOR_MS = 6_000L

    /** An unanswered laptop that answered within this long is "stale"; after it, "asleep". */
    const val STALE_FOR_MS = 60_000L

    /** The status of [view] at [nowMs]. */
    fun of(view: LaptopView, nowMs: Long): Status {
        val since = view.snapshot.sinceLiveMs(nowMs)
        val kind = when (view.state) {
            LaptopState.LIVE -> if (since != null && since <= LIVE_FOR_MS) StatusKind.LIVE else StatusKind.STALE
            LaptopState.CONNECTING -> StatusKind.CONNECTING
            LaptopState.OFFLINE -> if (since != null && since < STALE_FOR_MS) StatusKind.STALE else StatusKind.ASLEEP
            LaptopState.NO_WIFI -> StatusKind.OFF_WIFI
            LaptopState.UNPAIRED -> StatusKind.UNPAIRED
            LaptopState.UNAUTHORIZED, LaptopState.CERT_CHANGED -> StatusKind.REPAIR
            LaptopState.LOCKED -> StatusKind.LOCKED
        }
        return Status(kind, since, remote = kind == StatusKind.LIVE && view.snapshot.liveRemote)
    }
}
