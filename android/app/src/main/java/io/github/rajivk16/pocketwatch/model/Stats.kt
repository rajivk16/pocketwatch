package io.github.rajivk16.pocketwatch.model

/**
 * One reading of the laptop (`GET /stats`, SPEC section 2 "Stats v2"), already bounded by [StatsParser].
 *
 * The v2.1 fields are always present (with neutral defaults when the agent omits them); every v2 field is
 * optional: `null` or an empty list means the agent did not send it, so an old agent still renders.
 * Units follow the protocol names: percentages are 0..100, `*_kbps` are SI kilobits per second, `*_mbps`
 * are MiB per second and `*_mb` are MiB (see `core.Format` for display).
 */
data class Stats(
    val host: String,
    val cpu: Double,
    val ram: Double,
    val ramUsedGb: Double,
    val ramTotalGb: Double,
    val disk: Double?,
    val battery: Int?,
    val plugged: Boolean?,
    val uptimeS: Long,
    val claudeTotal: Int,
    val claudeActive: Int,
    val topProc: String,
    /** The agent's own clock (`ts`, epoch seconds), if sent. */
    val agentTimeS: Double? = null,
    // ---- v2 (all optional) ----
    val cores: List<Double> = emptyList(),
    val cpuMhz: Int? = null,
    val swap: Double? = null,
    val diskReadMbps: Double? = null,
    val diskWriteMbps: Double? = null,
    val netDownKbps: Double? = null,
    val netUpKbps: Double? = null,
    val procs: Int? = null,
    val batterySecs: Long? = null,
    val os: String? = null,
    val top: List<Proc> = emptyList(),
    val topMem: List<Proc> = emptyList(),
    val gpu: Gpu? = null,
    val claude: List<ClaudeSession> = emptyList(),
    // ---- 4.1 sensors (all optional; SPEC "Stats v3.1 additions") ----
    /** The processor's rated maximum clock, for the throttle ratio [cpuMhz] / [cpuMhzMax]. */
    val cpuMhzMax: Int? = null,
    /** Processor temperature: only ever from the optional sensor helper (Windows needs admin rights for it). */
    val cpuTempC: Double? = null,
    val coresPhysical: Int? = null,
    val threads: Int? = null,
    val handles: Int? = null,
    val wifi: Wifi? = null,
    val batteryDetail: BatteryDetail? = null,
    /** Fixed local drives, at most [SensorParser.MAX_DRIVES]. */
    val drives: List<Drive> = emptyList(),
    /** Readings of the optional elevated sensor helper, only while its file is fresh. */
    val sensors: Sensors? = null,
    /** What the agent says about the sensor helper; null from an agent older than 4.1. */
    val sensorHelper: SensorHelper? = null,
    /** What the agent says about HWiNFO; null when it does not say (older agent, not Windows). */
    val hwinfo: Hwinfo? = null,
    // ---- measured on the phone ----
    /** Round trip of the request that produced this reading. */
    val latencyMs: Long = 0,
    /** Phone wall-clock time when the reading arrived. */
    val seenAtMs: Long = 0,
) {
    /** One process in the agent's top lists. */
    data class Proc(val name: String, val cpu: Double, val memMb: Int)

    /** The laptop's GPU (from nvidia-smi when present); the power, clock and throttle fields are 4.1 additions. */
    data class Gpu(
        val name: String,
        val util: Double,
        val memUsedMb: Int,
        val memTotalMb: Int,
        val tempC: Int?,
        val powerW: Double? = null,
        val powerLimitW: Double? = null,
        val clockMhz: Int? = null,
        val clockMaxMhz: Int? = null,
        /** Active clock limits from a fixed vocabulary ("idle", "power", "thermal", ...); empty when none. */
        val throttle: List<String> = emptyList(),
        /** Performance state, "P0" (fastest) to "P12". */
        val pstate: String? = null,
    )

    /** The Wi-Fi link the laptop is on (`netsh wlan show interfaces`). */
    data class Wifi(val ssid: String, val signalPct: Int, val rxMbps: Double?, val txMbps: Double?, val radio: String?, val band: String?)

    /** The battery's wear and flow (WMI). [rateW] is positive while charging, negative while discharging. */
    data class BatteryDetail(val healthPct: Double?, val fullMwh: Int?, val designMwh: Int?, val rateW: Double?, val volts: Double?)

    /** One fixed drive: "C:", how full, free and total space in GB. */
    data class Drive(val mount: String, val usedPct: Double, val freeGb: Double, val totalGb: Double)

    /** Readings from the optional elevated sensor helper (`sensors.json`). */
    data class Sensors(
        val cpuTempC: Double?,
        val cpuPackageW: Double?,
        val fanRpm: List<Int>,
        val diskTempC: List<Int>,
        val moboTempC: Double?,
        val ageS: Int?,
        /** Where the readings came from. */
        val source: SensorSource = SensorSource.FILE,
        /** Up to [SensorParser.MAX_SENSOR_LIST] extra readings the owner chose to publish. */
        val list: List<Reading> = emptyList(),
    )

    /** One published sensor reading: "GPU Hot Spot", 71.0, "°C". */
    data class Reading(val label: String, val value: Double, val unit: String)

    /** The source of [Sensors]. */
    enum class SensorSource {
        /** HWiNFO's "Report value in Gadget" registry values. */
        HWINFO,

        /** The generic `sensors.json` file of a helper. */
        FILE,

        /** The Linux kernel's own sensors (hwmon), read by the agent without root. */
        KERNEL,

        /** macOS without admin rights: only the battery temperature, as a list reading. */
        MACOS,
    }

    /** Whether HWiNFO is publishing (Windows agents of 4.1 and later). */
    enum class Hwinfo {
        /** Fresh values. */
        RUNNING,

        /** Values were published once but HWiNFO is not running now. */
        NOT_RUNNING,

        /** Nothing was ever published. */
        ABSENT,
    }

    /** Whether the optional sensor helper is feeding the agent. */
    enum class SensorHelper {
        /** Fresh readings. */
        OK,

        /** The file exists but has not been updated for a while (the helper stopped). */
        STALE,

        /** The file exists but is not usable. */
        INVALID,

        /** No helper installed. */
        NONE,
    }

    /** One open Claude Code session. */
    data class ClaudeSession(val project: String, val working: Boolean, val idleS: Long)
}
