package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.data.History
import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.data.LaptopView
import io.github.rajivk16.pocketwatch.model.ActionInfo
import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.PairedLaptop
import io.github.rajivk16.pocketwatch.model.Run
import io.github.rajivk16.pocketwatch.model.StateSnapshot
import io.github.rajivk16.pocketwatch.model.Stats
import kotlin.math.sin

/** The states the samples cover: every state a widget must print honestly, plus the busy ones. */
enum class SampleState {
    /** Fresh readings, every optional field present. */
    LIVE,

    /** Fresh readings running hot (high load, low battery). */
    HOT,

    /** The laptop went quiet four minutes ago: last values, stale inks. */
    STALE,

    /** Off Wi-Fi with last values. */
    NO_WIFI,

    /** Never answered since pairing. */
    CONNECTING,

    /** Asleep with nothing known. */
    OFFLINE,

    /** Not paired. */
    UNPAIRED,

    /** The laptop refused the token. */
    REPAIR,

    /** Live, but an old agent: every optional field missing. */
    EMPTY,

    /** Live with an action running and another armed. */
    RUNNING,
}

/**
 * Deterministic sample readings in the real style, for the system picker previews, the Print setup preview
 * before any data arrives, and the debug Widget lab. Clearly samples: the host is "SAMPLE-LAPTOP".
 */
object Samples {
    /** The host name every sample shows. */
    const val HOST = "SAMPLE-LAPTOP"

    /** The action the RUNNING sample has armed. */
    const val ARMED_ID = "free"

    private const val STALE_MS = 4 * 60_000L
    private const val SECONDS = LaptopRepository.HISTORY_SIZE

    private val laptop = PairedLaptop(HOST, "192.168.1.20", PORT, "0".repeat(FP_LEN), ByteArray(0))

    /** Sample actions: one script, two AI clean-ups. */
    val actions = listOf(
        ActionInfo("tidy", "Clean stale helpers", "Close stale processes and empty the temp folder", "script", null, 1),
        ActionInfo(ARMED_ID, "Free memory", "Ask a quick Haiku session to free memory", "claude", "haiku", 3),
        ActionInfo("review", "Review", "A Sonnet pass over today's changes", "claude", "sonnet", 8),
    )

    /** The view for [state] at [nowMs]. */
    fun view(state: SampleState, nowMs: Long): LaptopView = when (state) {
        SampleState.LIVE -> live(nowMs, hot = false)
        SampleState.HOT -> live(nowMs, hot = true)
        SampleState.STALE -> live(nowMs - STALE_MS, hot = false).copy(snapshot = StateSnapshot(LaptopState.OFFLINE, nowMs - STALE_MS))
        SampleState.NO_WIFI -> live(nowMs - STALE_MS, hot = false).copy(snapshot = StateSnapshot(LaptopState.NO_WIFI, nowMs - STALE_MS))
        SampleState.CONNECTING -> bare(LaptopState.CONNECTING, null)
        SampleState.OFFLINE -> bare(LaptopState.OFFLINE, null)
        SampleState.UNPAIRED -> LaptopView(null, null, StateSnapshot.INITIAL, History(), emptyList(), null)
        SampleState.REPAIR -> live(nowMs, hot = false).copy(snapshot = StateSnapshot(LaptopState.UNAUTHORIZED, nowMs - STALE_MS))
        SampleState.EMPTY -> LaptopView(laptop, empty(nowMs), StateSnapshot(LaptopState.LIVE, nowMs), History(), emptyList(), null)
        SampleState.RUNNING -> live(nowMs, hot = false).copy(
            run = Run("r1", "tidy", "Tidy up", Run.STATE_RUNNING, "Closing 4 processes\nEmptying temp: 1.2 GB", ""),
        )
    }

    private fun bare(state: LaptopState, last: Long?) =
        LaptopView(laptop, null, StateSnapshot(state, last), History(), actions, null)

    private fun wave(seed: Double, base: Double, swing: Double, jitter: Double) = List(SECONDS) { i ->
        val t = i.toDouble()
        (base + swing * sin(t / SLOW + seed) + jitter * sin(t / FAST + seed * 2)).coerceIn(0.0, MAX_PERCENT)
    }

    private fun live(seenAt: Long, hot: Boolean): LaptopView {
        val lift = if (hot) HOT_LIFT else 0.0
        val cpu = wave(0.3, CPU_BASE + lift, CPU_SWING, CPU_JITTER)
        val ram = wave(1.1, RAM_BASE + lift / 2, RAM_SWING, RAM_JITTER)
        val down = wave(2.0, DOWN_BASE, DOWN_SWING, DOWN_JITTER).map { it * KBPS_SCALE }
        val up = wave(0.7, UP_BASE, UP_SWING, UP_JITTER).map { it * KBPS_SCALE / UP_DIV }
        val gpu = wave(1.7, GPU_BASE + lift / 2, GPU_SWING, GPU_JITTER)
        val gpuTemp = wave(0.9, GPU_TEMP_BASE + lift / 2, GPU_TEMP_SWING, 1.0)
        val gpuPower = wave(1.3, GPU_W_BASE + lift / 2, GPU_W_SWING, GPU_W_JITTER)
        val wifi = wave(0.4, WIFI_BASE, WIFI_SWING, 2.0)
        val stats = Stats(
            host = HOST, cpu = cpu.last(), ram = ram.last(), ramUsedGb = ram.last() / MAX_PERCENT * RAM_GB, ramTotalGb = RAM_GB,
            disk = DISK, battery = if (hot) LOW_BATTERY else BATTERY, plugged = false, uptimeS = UPTIME_S,
            claudeTotal = SESSIONS.size, claudeActive = SESSIONS.count { it.working }, topProc = "chrome",
            cores = List(CORES) { i -> (cpu.last() + CORE_SPREAD * sin(i * CORE_STEP) + if (hot && i % 3 == 0) CORE_HOT else 0.0).coerceIn(0.0, MAX_PERCENT) },
            cpuMhz = CPU_MHZ, swap = SWAP, netDownKbps = down.last(), netUpKbps = up.last(), procs = PROCS,
            batterySecs = BATTERY_SECS, os = "Windows 11",
            top = listOf(Stats.Proc("chrome", 18.2 + lift / 4, 1840), Stats.Proc("code", 9.4, 920), Stats.Proc("python", 6.1, 210)),
            gpu = Stats.Gpu(
                "RTX 4060 Laptop", gpu.last(), GPU_USED, GPU_TOTAL, if (hot) GPU_TEMP_HOT else GPU_TEMP,
                powerW = gpuPower.last(), powerLimitW = GPU_LIMIT_W, clockMhz = GPU_MHZ, clockMaxMhz = GPU_MHZ_MAX,
                throttle = if (hot) listOf("thermal") else listOf("power"), pstate = "P0",
            ),
            claude = SESSIONS, latencyMs = LATENCY, seenAtMs = seenAt,
            cpuMhzMax = CPU_MHZ_MAX, cpuTempC = if (hot) CPU_TEMP_HOT else CPU_TEMP, coresPhysical = CORES / 2,
            threads = THREADS, handles = HANDLES,
            wifi = Stats.Wifi("HOMENET-5G", wifi.last().toInt(), WIFI_RX, WIFI_TX, "802.11ax", "5 GHz"),
            batteryDetail = Stats.BatteryDetail(BATTERY_HEALTH, FULL_MWH, DESIGN_MWH, if (hot) -RATE_HOT_W else -RATE_W, VOLTS),
            drives = listOf(Stats.Drive("C:", DISK, DRIVE_C_FREE, DRIVE_C_TOTAL), Stats.Drive("D:", DRIVE_D_PCT, DRIVE_D_FREE, DRIVE_D_TOTAL)),
            sensors = Stats.Sensors(
                if (hot) CPU_TEMP_HOT else CPU_TEMP, CPU_PACKAGE_W, listOf(FAN_RPM), listOf(DISK_TEMP), null, 1,
                Stats.SensorSource.HWINFO, listOf(Stats.Reading("GPU Hot Spot", HOT_SPOT, "°C"), Stats.Reading("Core Max", CORE_MAX, "°C")),
            ),
            sensorHelper = Stats.SensorHelper.NONE, hwinfo = Stats.Hwinfo.RUNNING,
        )
        val history = History(cpu, ram, down, up, gpu, gpuTemp, gpuPower, wifi)
        return LaptopView(laptop, stats, StateSnapshot(LaptopState.LIVE, seenAt), history, actions, null)
    }

    private fun empty(nowMs: Long) = Stats(
        host = HOST, cpu = EMPTY_CPU, ram = EMPTY_RAM, ramUsedGb = 0.0, ramTotalGb = 0.0, disk = null, battery = null,
        plugged = null, uptimeS = EMPTY_UPTIME, claudeTotal = 0, claudeActive = 0, topProc = "", latencyMs = LATENCY, seenAtMs = nowMs,
    )

    private val SESSIONS = listOf(
        Stats.ClaudeSession("pocketwatch", true, 2),
        Stats.ClaudeSession("garden-site", true, 9),
        Stats.ClaudeSession("agent-tools", false, 260),
        Stats.ClaudeSession("notes", false, 1500),
        Stats.ClaudeSession("dotfiles", false, 4200),
    )

    private const val PORT = 8765
    private const val FP_LEN = 64
    private const val SLOW = 9.0
    private const val FAST = 2.3
    private const val MAX_PERCENT = 100.0
    private const val HOT_LIFT = 52.0
    private const val CPU_BASE = 34.0
    private const val CPU_SWING = 14.0
    private const val CPU_JITTER = 8.0
    private const val RAM_BASE = 61.0
    private const val RAM_SWING = 3.0
    private const val RAM_JITTER = 1.5
    private const val DOWN_BASE = 30.0
    private const val DOWN_SWING = 22.0
    private const val DOWN_JITTER = 14.0
    private const val UP_BASE = 20.0
    private const val UP_SWING = 12.0
    private const val UP_JITTER = 6.0
    private const val UP_DIV = 6.0
    private const val KBPS_SCALE = 80.0
    private const val GPU_BASE = 28.0
    private const val GPU_SWING = 12.0
    private const val GPU_JITTER = 6.0
    private const val RAM_GB = 16.0
    private const val DISK = 58.0
    private const val BATTERY = 84
    private const val LOW_BATTERY = 9
    private const val UPTIME_S = 186_400L
    private const val CORES = 12
    private const val CORE_SPREAD = 22.0
    private const val CORE_STEP = 1.9
    private const val CORE_HOT = 30.0
    private const val CPU_MHZ = 3400
    private const val SWAP = 3.0
    private const val PROCS = 241
    private const val BATTERY_SECS = 7_560L
    private const val GPU_USED = 2100
    private const val GPU_TOTAL = 8192
    private const val GPU_TEMP = 61
    private const val LATENCY = 42L
    private const val GPU_TEMP_HOT = 88
    private const val GPU_TEMP_BASE = 58.0
    private const val GPU_TEMP_SWING = 4.0
    private const val GPU_W_BASE = 34.0
    private const val GPU_W_SWING = 10.0
    private const val GPU_W_JITTER = 4.0
    private const val GPU_LIMIT_W = 80.0
    private const val GPU_MHZ = 1530
    private const val GPU_MHZ_MAX = 2100
    private const val WIFI_BASE = 78.0
    private const val WIFI_SWING = 6.0
    private const val WIFI_RX = 866.0
    private const val WIFI_TX = 433.0
    private const val CPU_MHZ_MAX = 4100
    private const val CPU_TEMP = 67.0
    private const val CPU_TEMP_HOT = 94.0
    private const val CPU_PACKAGE_W = 18.5
    private const val FAN_RPM = 2400
    private const val DISK_TEMP = 41
    private const val HOT_SPOT = 71.0
    private const val CORE_MAX = 73.0
    private const val THREADS = 3120
    private const val HANDLES = 98_400
    private const val BATTERY_HEALTH = 87.4
    private const val FULL_MWH = 41_520
    private const val DESIGN_MWH = 47_520
    private const val RATE_W = 14.2
    private const val RATE_HOT_W = 41.8
    private const val VOLTS = 11.6
    private const val DRIVE_C_FREE = 196.0
    private const val DRIVE_C_TOTAL = 476.0
    private const val DRIVE_D_PCT = 34.0
    private const val DRIVE_D_FREE = 615.0
    private const val DRIVE_D_TOTAL = 931.0
    private const val EMPTY_CPU = 12.0
    private const val EMPTY_RAM = 40.0
    private const val EMPTY_UPTIME = 3600L
}
