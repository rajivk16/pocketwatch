package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.core.Format
import io.github.rajivk16.pocketwatch.model.Stats
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Why the GPU is held below its clock, as the app names it (idle and settings limits are not news). */
enum class Limit {
    /** Thermal slowdown (software or hardware). */
    THERMAL,

    /** Power cap or power brake. */
    POWER,

    /** A hardware slowdown without a stated cause. */
    HARDWARE,
}

/** The graphics chip's sensors. [powerShare] is power over its limit (0..1) when both are known. */
data class GpuSensor(
    val tempC: Int?,
    val power: String?,
    val powerShare: Double?,
    val clock: String?,
    val pstate: String?,
    val limit: Limit?,
    val hot: Boolean,
)

/** The processor's sensors: temperature and package power only from a sensor helper, clocks from the agent. */
data class CpuSensor(val tempC: Int?, val power: String?, val fans: List<Int>, val clock: String?, val clockPct: Int?, val hot: Boolean)

/** Battery wear and flow. [rate] is signed ("+24.5 W" charging, "-14.2 W" discharging). */
data class BatterySensor(val healthPct: Int?, val rate: String?, val charging: Boolean?, val left: String?, val capacity: String?)

/** The Wi-Fi link: SSID, signal (and 0..4 [bars]), link rates, band and radio. */
data class WifiSensor(val ssid: String, val signalPct: Int, val bars: Int, val link: String?, val band: String?, val radio: String?)

/** One fixed drive. */
data class DriveSensor(val mount: String, val usedPct: Double, val free: String, val total: String, val full: Boolean)

/** One extra published reading ("GPU Hot Spot", "71 °C"). */
data class ExtraSensor(val label: String, val value: String)

/** Everything the Live "Sensors" section can print; each part is null or empty when the agent does not report it. */
data class SensorPanel(
    val gpu: GpuSensor?,
    val cpu: CpuSensor?,
    val battery: BatterySensor?,
    val wifi: WifiSensor?,
    val drives: List<DriveSensor>,
    val extras: List<ExtraSensor>,
    val source: Stats.SensorSource?,
) {
    /** True when there is nothing to print. */
    val empty: Boolean get() = gpu == null && cpu == null && battery == null && wifi == null && drives.isEmpty() && extras.isEmpty()
}

/** Pure derivations and formatting for the sensor readings, table-tested. */
object SensorFacts {
    /** A GPU at or above this (Celsius) is hot. */
    const val HOT_GPU_C = 85

    /** A processor at or above this (Celsius) is hot. */
    const val HOT_CPU_C = 90

    /** A processor at or above this (Celsius) is running warm whatever its load. */
    const val WARM_CPU_C = 80

    /** A drive at or above this percent is nearly full. */
    const val FULL_DRIVE = 90.0

    private const val PERCENT = 100.0
    private const val MHZ_PER_GHZ = 1000.0
    private const val MAX_EXTRAS = 6
    private const val BAR_STEP = 25
    private const val MAX_BARS = 4
    private const val MIN_RATE_W = 0.05

    /** The processor's clock as a whole percent of its rated (base) clock, or null when either is unknown; above 100 in turbo. */
    fun clockPct(s: Stats): Int? {
        val now = s.cpuMhz?.takeIf { it > 0 } ?: return null
        val max = s.cpuMhzMax?.takeIf { it > 0 } ?: return null
        return (now * PERCENT / max).roundToInt().coerceIn(0, 2 * PERCENT.toInt())
    }

    /** The most serious named limit in [throttle] (thermal, then power, then hardware), or null. */
    fun limit(throttle: List<String>): Limit? = when {
        "thermal" in throttle || "hw-thermal" in throttle -> Limit.THERMAL
        "power" in throttle || "power-brake" in throttle -> Limit.POWER
        "hw" in throttle -> Limit.HARDWARE
        else -> null
    }

    /** 0 to 4 signal bars: one per started quarter above zero. */
    fun bars(signalPct: Int): Int = if (signalPct <= 0) 0 else ((signalPct + BAR_STEP - 1) / BAR_STEP).coerceIn(1, MAX_BARS)

    /** "42.3 W" (one decimal under 100 W, whole above). */
    fun watts(w: Double): String = if (abs(w) < PERCENT) String.format(Locale.ROOT, "%.1f W", w) else String.format(Locale.ROOT, "%.0f W", w)

    /** "+24.5 W" or "-14.2 W"; "0.0 W" when idle. */
    fun signedWatts(w: Double): String = when {
        w >= MIN_RATE_W -> "+" + watts(w)
        w <= -MIN_RATE_W -> "-" + watts(-w)
        else -> watts(0.0)
    }

    /** "1.4 / 4.1 GHz" or "1.4 GHz". */
    fun ghz(mhz: Int?, maxMhz: Int?): String? {
        val now = mhz?.takeIf { it > 0 } ?: return null
        val max = maxMhz?.takeIf { it > 0 }
        return if (max == null) String.format(Locale.ROOT, "%.1f GHz", now / MHZ_PER_GHZ)
        else String.format(Locale.ROOT, "%.1f / %.1f GHz", now / MHZ_PER_GHZ, max / MHZ_PER_GHZ)
    }

    /** "866 / 433 Mb/s", one rate when only one is known. */
    fun link(rx: Double?, tx: Double?): String? = when {
        rx != null && tx != null -> String.format(Locale.ROOT, "%.0f / %.0f Mb/s", rx, tx)
        rx != null -> String.format(Locale.ROOT, "%.0f Mb/s", rx)
        tx != null -> String.format(Locale.ROOT, "%.0f Mb/s", tx)
        else -> null
    }

    /** "120 GB" from gigabytes, "1.8 TB" above a thousand. */
    fun gigabytes(gb: Double): String = Format.megabytes(gb * MB_PER_GB)

    /** A published reading as text: "71 °C", "3.1 W", "2100 RPM". */
    fun reading(value: Double, unit: String): String {
        val number = if (abs(value) >= PERCENT || value == value.roundToInt().toDouble()) {
            String.format(Locale.ROOT, "%.0f", value)
        } else {
            String.format(Locale.ROOT, "%.1f", value)
        }
        return if (unit.isEmpty()) number else "$number $unit"
    }

    /** The panel for [s]. */
    fun panel(s: Stats): SensorPanel {
        val g = s.gpu
        val gpu = g?.takeIf { it.tempC != null || it.powerW != null || it.clockMhz != null }?.let {
            GpuSensor(
                tempC = it.tempC,
                power = it.powerW?.let(::watts),
                powerShare = if (it.powerW != null && it.powerLimitW != null) (it.powerW / it.powerLimitW).coerceIn(0.0, 1.0) else null,
                clock = ghz(it.clockMhz, it.clockMaxMhz),
                pstate = it.pstate,
                limit = limit(it.throttle),
                hot = (it.tempC ?: 0) >= HOT_GPU_C || limit(it.throttle) == Limit.THERMAL,
            )
        }
        val sensors = s.sensors
        val cpuTemp = s.cpuTempC?.roundToInt()
        val cpu = if (cpuTemp == null && sensors?.cpuPackageW == null && sensors?.fanRpm.isNullOrEmpty() && s.cpuMhzMax == null) null else CpuSensor(
            tempC = cpuTemp,
            power = sensors?.cpuPackageW?.let(::watts),
            fans = sensors?.fanRpm.orEmpty(),
            clock = ghz(s.cpuMhz, null),
            clockPct = clockPct(s),
            hot = (cpuTemp ?: 0) >= HOT_CPU_C,
        )
        val b = s.batteryDetail
        val battery = b?.takeIf { s.battery != null }?.let {
            BatterySensor(
                healthPct = it.healthPct?.roundToInt(),
                rate = it.rateW?.takeIf { r -> abs(r) >= MIN_RATE_W }?.let(::signedWatts),
                charging = it.rateW?.let { r -> r > 0.0 },
                left = s.batterySecs?.takeIf { s.plugged != true }?.let(Format::duration),
                capacity = if (it.fullMwh != null && it.designMwh != null) {
                    String.format(Locale.ROOT, "%.1f / %.1f Wh", it.fullMwh / MWH_PER_WH, it.designMwh / MWH_PER_WH)
                } else {
                    null
                },
            )
        }
        val wifi = s.wifi?.let { WifiSensor(it.ssid, it.signalPct, bars(it.signalPct), link(it.rxMbps, it.txMbps), it.band, it.radio) }
        val drives = s.drives.map { DriveSensor(it.mount, it.usedPct, gigabytes(it.freeGb), gigabytes(it.totalGb), it.usedPct >= FULL_DRIVE) }
        // An extra reading that repeats one the rows already print (the package temperature, a fan) is left out.
        val shown = listOfNotNull(s.cpuTempC, sensors?.cpuPackageW) + sensors?.fanRpm.orEmpty().map { it.toDouble() } +
            sensors?.diskTempC.orEmpty().map { it.toDouble() } + listOfNotNull(g?.tempC?.toDouble(), g?.powerW)
        val extras = sensors?.list.orEmpty()
            .filter { r -> shown.none { abs(it - r.value) < SAME_READING } }
            .take(MAX_EXTRAS).map { ExtraSensor(it.label, reading(it.value, it.unit)) }
        return SensorPanel(gpu, cpu, battery, wifi, drives, extras, sensors?.source)
    }

    private const val MB_PER_GB = 1024.0
    private const val MWH_PER_WH = 1000.0
    private const val SAME_READING = 0.05
}
