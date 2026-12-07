package io.github.rajivk16.pocketwatch.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Short, printable figures for widgets and screens: "1.2 MB/s", "16 GB", "2d 5h", "4 min".
 *
 * Units are binary with the familiar labels (1 KB = 1024 B), as Windows Task Manager shows the same laptop,
 * with one decimal below 10 and none above. The agent's `*_mb` and `*_mbps` fields are MiB; its
 * `*_kbps` fields are SI kilobits per second.
 * The output is ASCII and locale-independent so widgets never shift width with the system language.
 */
object Format {
    private const val STEP = 1024.0
    private const val ONE_DECIMAL_BELOW = 9.95
    private val UNITS = listOf("B", "KB", "MB", "GB", "TB", "PB")

    private const val BYTES_PER_KILOBIT = 125.0
    private const val BYTES_PER_MEGABYTE = 1_048_576.0

    private const val SECOND = 1L
    private const val MINUTE = 60 * SECOND
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR
    private const val MS_PER_SECOND = 1000L
    private const val JUST_NOW_SECONDS = 10L

    /** A byte count: "0 B", "512 B", "1.5 KB", "12 MB", "3.4 GB". Negative and non-finite input reads as 0. */
    fun bytes(bytes: Double): String {
        var v = if (bytes.isFinite()) bytes.coerceAtLeast(0.0) else 0.0
        var unit = 0
        // Round first, so 999.96 KB becomes "1.0 MB" rather than "1000 KB".
        while (unit < UNITS.lastIndex && rounded(v) >= STEP) {
            v /= STEP
            unit++
        }
        return "${number(v, unit > 0)} ${UNITS[unit]}"
    }

    /** A transfer rate in bytes per second: "1.2 MB/s". */
    fun rate(bytesPerSecond: Double): String = bytes(bytesPerSecond) + "/s"

    /** A rate given in kilobits per second (the agent's `net_*_kbps`), shown in bytes per second. */
    fun rateFromKbps(kbps: Double): String = rate(kbps * BYTES_PER_KILOBIT)

    /** A rate given in MiB per second (the agent's `disk_*_mbps`). */
    fun rateFromMBps(mbps: Double): String = rate(mbps * BYTES_PER_MEGABYTE)

    /** A size given in MiB (the agent's `mem_mb`): "512 MB", "16 GB". */
    fun megabytes(mb: Double): String = bytes(mb * BYTES_PER_MEGABYTE)

    /** A whole percentage: "42%". Clamped to 0..100. */
    fun percent(value: Double): String =
        "${(if (value.isFinite()) value else 0.0).coerceIn(0.0, 100.0).roundToLong()}%"

    /** A duration with its two largest units: "45s", "12m 5s", "5h 12m", "2d 5h", "3d". */
    fun duration(seconds: Long): String {
        val s = seconds.coerceAtLeast(0)
        val (big, bigName, small, smallName) = when {
            s >= DAY -> Units(s / DAY, "d", s % DAY / HOUR, "h")
            s >= HOUR -> Units(s / HOUR, "h", s % HOUR / MINUTE, "m")
            s >= MINUTE -> Units(s / MINUTE, "m", s % MINUTE, "s")
            else -> return "${s}s"
        }
        return if (small == 0L) "$big$bigName" else "$big$bigName $small$smallName"
    }

    /** How long ago, in one unit: "now", "12 s", "4 min", "3 h", "2 d". */
    fun age(ms: Long): String {
        val s = ms.coerceAtLeast(0) / MS_PER_SECOND
        return when {
            s < JUST_NOW_SECONDS -> "now"
            s < MINUTE -> "$s s"
            s < HOUR -> "${s / MINUTE} min"
            s < DAY -> "${s / HOUR} h"
            else -> "${s / DAY} d"
        }
    }

    private data class Units(val big: Long, val bigName: String, val small: Long, val smallName: String)

    private fun rounded(v: Double): Double =
        if (v < ONE_DECIMAL_BELOW) (v * 10).roundToLong() / 10.0 else v.roundToLong().toDouble()

    private fun number(v: Double, decimals: Boolean): String =
        if (decimals && abs(v) < ONE_DECIMAL_BELOW) String.format(Locale.ROOT, "%.1f", v)
        else v.roundToLong().toString()
}
