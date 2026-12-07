package io.github.rajivk16.pocketwatch.model

import io.github.rajivk16.pocketwatch.core.Json
import io.github.rajivk16.pocketwatch.core.Untrusted

/**
 * The 4.1 sensor parts of a `/stats` body (SPEC "Stats v3.1 additions"): GPU power and clocks, Wi-Fi, battery
 * wear, drives and the optional sensor helper. Same rules as [StatsParser]: clamp, clean, cap, wrong types read
 * as absent, never throw. A reading that cannot be trusted is dropped rather than shown as zero.
 */
object SensorParser {
    /** At most this many drives. */
    const val MAX_DRIVES = 4

    /** At most this many throttle reasons. */
    const val MAX_THROTTLE = 8

    /** At most this many fans or drive temperatures. */
    const val MAX_SENSOR_ITEMS = 4

    /** At most this many extra published readings. */
    const val MAX_SENSOR_LIST = 10

    /** Longest SSID kept (the 802.11 limit). */
    const val MAX_SSID = 32

    /** Longest sensor label kept. */
    const val MAX_LABEL = 40

    private const val MAX_RADIO = 16
    private const val MAX_BAND = 8
    private const val MAX_MOUNT = 8
    private const val MAX_UNIT = 8
    private const val PCT = 100.0
    private const val HEALTH_MAX = 150.0
    private const val TEMP_MIN = -20.0
    private const val TEMP_MAX = 150.0
    private const val WATTS_MAX = 1000.0
    private const val RATE_W_MAX = 500.0
    private const val VOLTS_MAX = 40.0
    private const val MBPS_MAX = 100_000.0
    private const val MWH_MAX = 10_000_000
    private const val GB_MAX = 1_000_000.0
    private const val RPM_MAX = 20_000
    private const val AGE_MAX = 3600
    private const val READING_ABS_MAX = 1e9

    /** The words the agent may use for a GPU clock limit; anything else is dropped. */
    val THROTTLE_WORDS = setOf("idle", "app", "power", "hw", "sync", "thermal", "hw-thermal", "power-brake", "display")

    /** A temperature in Celsius, or null outside what a laptop sensor can read. */
    fun temp(v: Double?): Double? = v?.takeIf { it in TEMP_MIN..TEMP_MAX }

    /** Watts, 0..1000. */
    fun watts(v: Double?): Double? = Untrusted.clamp(v, 0.0, WATTS_MAX)

    /** Known throttle words, de-duplicated, in the agent's order. */
    fun throttle(arr: Json.Arr?): List<String> = arr?.items.orEmpty().asSequence()
        .mapNotNull { (it as? Json.Str)?.value?.lowercase() }
        .filter { it in THROTTLE_WORDS }.distinct().take(MAX_THROTTLE).toList()

    /** The Wi-Fi object, or null without an SSID or a signal. */
    fun wifi(w: Json.Obj): Stats.Wifi? {
        val ssid = Untrusted.text(w.str("ssid"), MAX_SSID)
        val signal = Untrusted.clampInt(w.num("signal_pct"), 0, PCT.toInt()) ?: return null
        if (ssid.isEmpty()) return null
        return Stats.Wifi(
            ssid = ssid,
            signalPct = signal,
            rxMbps = Untrusted.clamp(w.num("rx_mbps"), 0.0, MBPS_MAX),
            txMbps = Untrusted.clamp(w.num("tx_mbps"), 0.0, MBPS_MAX),
            radio = w.str("radio")?.let { Untrusted.text(it, MAX_RADIO) }?.ifEmpty { null },
            band = w.str("band")?.let { Untrusted.text(it, MAX_BAND) }?.ifEmpty { null },
        )
    }

    /** Battery wear and flow, or null when it says nothing at all. */
    fun battery(b: Json.Obj): Stats.BatteryDetail? {
        val d = Stats.BatteryDetail(
            healthPct = Untrusted.clamp(b.num("health_pct"), 0.0, HEALTH_MAX),
            fullMwh = Untrusted.clampInt(b.num("full_mwh"), 0, MWH_MAX)?.takeIf { it > 0 },
            designMwh = Untrusted.clampInt(b.num("design_mwh"), 0, MWH_MAX)?.takeIf { it > 0 },
            rateW = Untrusted.clamp(b.num("rate_w"), -RATE_W_MAX, RATE_W_MAX),
            volts = Untrusted.clamp(b.num("volts"), 0.0, VOLTS_MAX)?.takeIf { it > 0.0 },
        )
        return d.takeIf { it.healthPct != null || it.fullMwh != null || it.rateW != null || it.volts != null }
    }

    /** Fixed drives, each with a mount name and a positive size. */
    fun drives(arr: Json.Arr?): List<Stats.Drive> = arr?.items.orEmpty().asSequence()
        .mapNotNull { it as? Json.Obj }
        .mapNotNull { d ->
            val mount = Untrusted.text(d.str("mount"), MAX_MOUNT)
            val total = Untrusted.clamp(d.num("total_gb"), 0.0, GB_MAX)
            val used = Untrusted.clamp(d.num("used_pct"), 0.0, PCT)
            if (mount.isEmpty() || total == null || total <= 0.0 || used == null) null
            else Stats.Drive(mount, used, (Untrusted.clamp(d.num("free_gb"), 0.0, GB_MAX) ?: 0.0).coerceAtMost(total), total)
        }
        .take(MAX_DRIVES).toList()

    /** The helper's readings, or null when none of them is usable. */
    fun sensors(o: Json.Obj): Stats.Sensors? {
        val s = Stats.Sensors(
            cpuTempC = temp(o.num("cpu_temp_c")),
            cpuPackageW = watts(o.num("cpu_package_w")),
            fanRpm = ints(o.arr("fan_rpm"), 0, RPM_MAX),
            diskTempC = ints(o.arr("disk_temp_c"), TEMP_MIN.toInt(), TEMP_MAX.toInt()),
            moboTempC = temp(o.num("mobo_temp_c")),
            ageS = Untrusted.clampInt(o.num("age_s"), 0, AGE_MAX),
            source = when (o.str("source")) {
                "hwinfo" -> Stats.SensorSource.HWINFO
                "kernel" -> Stats.SensorSource.KERNEL
                "macos" -> Stats.SensorSource.MACOS
                else -> Stats.SensorSource.FILE
            },
            list = readings(o.arr("list")),
        )
        val empty = s.cpuTempC == null && s.cpuPackageW == null && s.fanRpm.isEmpty() && s.diskTempC.isEmpty() &&
            s.moboTempC == null && s.list.isEmpty()
        return s.takeIf { !empty }
    }

    /** The helper state word, or null when unknown. */
    fun helper(word: String?): Stats.SensorHelper? = when (word) {
        "ok" -> Stats.SensorHelper.OK
        "stale" -> Stats.SensorHelper.STALE
        "invalid" -> Stats.SensorHelper.INVALID
        "none" -> Stats.SensorHelper.NONE
        else -> null
    }

    /** The HWiNFO state word, or null when unknown. */
    fun hwinfo(word: String?): Stats.Hwinfo? = when (word) {
        "running" -> Stats.Hwinfo.RUNNING
        "not_running" -> Stats.Hwinfo.NOT_RUNNING
        "absent" -> Stats.Hwinfo.ABSENT
        else -> null
    }

    private fun ints(arr: Json.Arr?, min: Int, max: Int): List<Int> = arr?.items.orEmpty().asSequence()
        .mapNotNull { (it as? Json.Num)?.value }
        .filter { it >= min && it <= max }
        .map { it.toInt() }.take(MAX_SENSOR_ITEMS).toList()

    private fun readings(arr: Json.Arr?): List<Stats.Reading> = arr?.items.orEmpty().asSequence()
        .mapNotNull { it as? Json.Obj }
        .mapNotNull { r ->
            val label = Untrusted.text(r.str("label"), MAX_LABEL)
            val value = r.num("value")?.takeIf { kotlin.math.abs(it) <= READING_ABS_MAX }
            if (label.isEmpty() || value == null) null else Stats.Reading(label, value, Untrusted.text(r.str("unit"), MAX_UNIT))
        }
        .take(MAX_SENSOR_LIST).toList()
}
