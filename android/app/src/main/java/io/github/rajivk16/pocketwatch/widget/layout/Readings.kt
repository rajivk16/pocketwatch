package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.core.Format
import io.github.rajivk16.pocketwatch.model.Stats
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Turns readings into printed figures: whole percentages, split rates ("1.2" and "MB/s"), memory, clock speed
 * and the footer's parts. Never invents a number: a missing value prints as [NONE].
 */
object Readings {
    /** What a missing figure prints as. */
    const val NONE = "--"

    private const val PERCENT_MAX = 100
    private const val MHZ_PER_GHZ = 1000.0

    /** "42" for 41.6, [NONE] for null or non-finite. */
    fun pct(v: Double?): String =
        if (v == null || !v.isFinite()) NONE else v.roundToInt().coerceIn(0, PERCENT_MAX).toString()

    /** True when [v] is at or above [HOT]. */
    fun hot(v: Double?): Boolean = v != null && v >= HOT

    /** At or above this, a percentage is shown hot (error colours). */
    const val HOT = 85.0

    /** A rate in kbps as a number and a unit: ("1.2", "MB/s"); ([NONE], "") when unknown. */
    fun rate(kbps: Double?): Pair<String, String> {
        if (kbps == null || !kbps.isFinite()) return NONE to ""
        val text = Format.rateFromKbps(kbps)
        val cut = text.indexOf(' ')
        return if (cut < 0) text to "" else text.substring(0, cut) to text.substring(cut + 1)
    }

    /** A rate in kbps in one piece: "1.2 MB/s". */
    fun rateText(kbps: Double): String = Format.rateFromKbps(kbps)

    /** A rate in MiB/s in one piece: "1.2 MB/s". */
    fun mbpsText(mbps: Double): String = Format.rateFromMBps(mbps)

    /** "12.4 / 16 GB". */
    fun memory(s: Stats): String? {
        if (s.ramTotalGb <= 0) return null
        return String.format(Locale.ROOT, "%.1f / %.0f GB", s.ramUsedGb, s.ramTotalGb)
    }

    /** "10.1 GB" (used only), for narrow rows. */
    fun memoryShort(s: Stats): String = String.format(Locale.ROOT, "%.1f GB", s.ramUsedGb)

    /** "512 MB", "1.2 GB" from MiB. */
    fun megabytes(mb: Int): String = Format.megabytes(mb.toDouble())

    /** "3.4 GHz" from MHz. */
    fun clock(mhz: Int?): String? = mhz?.takeIf { it > 0 }?.let { String.format(Locale.ROOT, "%.1f GHz", it / MHZ_PER_GHZ) }

    /** "2h 5m" ([Format.duration]). */
    fun duration(seconds: Long): String = Format.duration(seconds)

    /** "4 min" ([Format.age]) from seconds. */
    fun idle(seconds: Long): String = Format.age(seconds * MS_PER_SECOND)

    /** "61°C". */
    fun temp(c: Int): String = "$c°C"

    /** "42 W" (whole watts; one decimal under 10). */
    fun watts(w: Double): String =
        if (kotlin.math.abs(w) < TEN) String.format(Locale.ROOT, "%.1f W", w) else String.format(Locale.ROOT, "%.0f W", w)

    /** "+24 W" while charging, "-14 W" while draining, null when idle or unknown. */
    fun signedWatts(w: Double?): String? = when {
        w == null || kotlin.math.abs(w) < MIN_RATE_W -> null
        w > 0 -> "+" + watts(w)
        else -> "-" + watts(-w)
    }

    /** The GPU row's value in versions from longest to shortest: "41% · 61°C · 42 W", "41% 61°C", "41%". */
    fun gpuRow(g: Stats.Gpu): List<String> {
        val util = pct(g.util) + "%"
        val temp = g.tempC?.let(::temp)
        val power = g.powerW?.let(::watts)
        return listOfNotNull(
            listOfNotNull(util, temp, power).joinToString(" · ").takeIf { temp != null || power != null },
            temp?.let { "$util $it" },
            util,
        ).distinct()
    }

    /** The Wi-Fi row's value in versions: "HomeNet 82%", "82%". */
    fun wifiRow(w: Stats.Wifi): List<String> = listOf("${w.ssid} ${w.signalPct}%", "${w.signalPct}%")

    private const val MS_PER_SECOND = 1000L
    private const val TEN = 10.0
    private const val MIN_RATE_W = 0.05
}
