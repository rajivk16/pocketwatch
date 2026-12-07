package io.github.rajivk16.pocketwatch.ui.state

import androidx.annotation.StringRes
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.model.Stats
import kotlin.math.roundToInt

/** Which sensor a Laptop-tab line is about. */
enum class SensorCheck { CPU_TEMP, GPU, BATTERY, WIFI, DRIVES, DISK_TEMP, FANS }

/** Where a reading comes from, or why it is missing; the view words it. */
enum class SensorState {
    /** Read by the agent itself, no helper needed. */
    AGENT,

    /** From HWiNFO's published values. */
    HWINFO,

    /** From the generic sensor helper file. */
    HELPER,

    /** Not reported by the laptop (no such hardware, or nothing connected). */
    NOT_REPORTED,

    /** Needs the optional sensor helper (Windows hides it from programs without admin rights). */
    NEEDS_HELPER,

    /** Needs the helper, and HWiNFO was set up but is not running now. */
    HWINFO_STOPPED,

    /** Needs the helper, and the helper's file stopped updating. */
    HELPER_STALE,

    /** The agent is older than 4.1 and does not say. */
    OLD_AGENT,
}

/** One line: the [check], where it comes from, and a short value ("61°C", "87%"), or null. */
data class SensorLine(val check: SensorCheck, val state: SensorState, val value: String?) {
    /** True when the reading is there. */
    val present: Boolean get() = state == SensorState.AGENT || state == SensorState.HWINFO || state == SensorState.HELPER
}

/** The Laptop tab's sensors block: the lines and the one hint to show (for the processor temperature). */
data class SensorReport(val lines: List<SensorLine>, val hint: SensorState?)

/** Pure mapping from a reading to the [SensorReport]. */
object SensorReports {
    /** The report for [s], or null with no reading at all. */
    fun of(s: Stats?): SensorReport? {
        s ?: return null
        val sensors = s.sensors
        val helperSource = when (sensors?.source) {
            Stats.SensorSource.HWINFO -> SensorState.HWINFO
            Stats.SensorSource.FILE -> SensorState.HELPER
            Stats.SensorSource.KERNEL, Stats.SensorSource.MACOS -> SensorState.AGENT
            null -> null
        }
        val missing = when {
            s.hwinfo == Stats.Hwinfo.NOT_RUNNING -> SensorState.HWINFO_STOPPED
            s.sensorHelper == Stats.SensorHelper.STALE -> SensorState.HELPER_STALE
            s.hwinfo == null && s.sensorHelper == null -> SensorState.OLD_AGENT
            else -> SensorState.NEEDS_HELPER
        }
        val cpuTemp = s.cpuTempC?.roundToInt()
        val lines = listOf(
            SensorLine(SensorCheck.CPU_TEMP, if (cpuTemp != null) helperSource ?: SensorState.HELPER else missing, cpuTemp?.let { "$it°C" }),
            agent(SensorCheck.GPU, s.gpu?.let { g -> g.tempC?.let { "$it°C" } ?: g.name }),
            agent(SensorCheck.BATTERY, s.batteryDetail?.healthPct?.let { "${it.roundToInt()}%" }, s.battery != null && s.batteryDetail != null),
            agent(SensorCheck.WIFI, s.wifi?.let { "${it.signalPct}%" }),
            agent(SensorCheck.DRIVES, s.drives.size.takeIf { it > 0 }?.toString()),
            SensorLine(
                SensorCheck.DISK_TEMP, if (sensors?.diskTempC.isNullOrEmpty()) missing else helperSource ?: SensorState.HELPER,
                sensors?.diskTempC?.firstOrNull()?.let { "$it°C" },
            ),
            SensorLine(
                SensorCheck.FANS, if (sensors?.fanRpm.isNullOrEmpty()) missing else helperSource ?: SensorState.HELPER,
                sensors?.fanRpm?.firstOrNull()?.let { "$it rpm" },
            ),
        )
        return SensorReport(lines, if (cpuTemp == null) missing else null)
    }

    private fun agent(check: SensorCheck, value: String?, present: Boolean = value != null) =
        SensorLine(check, if (present) SensorState.AGENT else SensorState.NOT_REPORTED, value)
}

/** The one piece of sensor advice for [SensorState] on the laptop's system ([os] as the agent reports it). */
object SensorHints {
    @StringRes
    fun of(state: SensorState, os: String?): Int? = when (state) {
        SensorState.NEEDS_HELPER -> when {
            os == null -> R.string.sensors_hint_needs_other
            os.startsWith("Windows") -> R.string.sensors_hint_needs_windows
            os.startsWith("Darwin") -> R.string.sensors_hint_needs_macos
            os.startsWith("Linux") -> R.string.sensors_hint_needs_linux
            else -> R.string.sensors_hint_needs_other
        }
        SensorState.HWINFO_STOPPED -> R.string.sensors_hint_hwinfo_stopped
        SensorState.HELPER_STALE -> R.string.sensors_hint_helper_stale
        SensorState.OLD_AGENT -> R.string.sensors_hint_old_agent
        else -> null
    }
}
