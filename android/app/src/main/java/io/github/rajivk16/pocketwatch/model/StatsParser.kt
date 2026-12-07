package io.github.rajivk16.pocketwatch.model

import io.github.rajivk16.pocketwatch.core.Json
import io.github.rajivk16.pocketwatch.core.JsonReader
import io.github.rajivk16.pocketwatch.core.Untrusted

/**
 * Turns a `/stats` body into [Stats]. The body is untrusted: numbers are clamped, strings cleaned and cut,
 * lists capped, wrong types read as absent. Never throws; returns null only if the body is not a JSON object.
 */
object StatsParser {
    const val MAX_HOST = 40
    const val MAX_TOP_PROC = 40
    const val MAX_CORES = 64
    const val MAX_TOP = 3
    const val MAX_PROC_NAME = 24
    const val MAX_CLAUDE = 8
    const val MAX_PROJECT = 28
    const val MAX_OS = 40
    const val MAX_GPU_NAME = 40

    private const val PCT_MAX = 100.0
    private const val GB_MAX = 100_000.0
    private const val COUNT_MAX = 999
    private const val PROCS_MAX = 1_000_000
    private const val MHZ_MAX = 20_000
    private const val RATE_MAX = 100_000_000.0 // 100 Gbit/s or 100 TB/s: anything above is nonsense
    private const val MB_MAX = 10_000_000
    private const val TEMP_MIN = -50
    private const val TEMP_MAX = 150
    private const val SECONDS_MAX = 10L * 365 * 24 * 3600 // ten years
    private const val TS_MAX = 1e11
    private const val HANDLES_MAX = 100_000_000
    private const val GPU_MHZ_MAX = 10_000
    private val PSTATE = Regex("P[0-9]{1,2}")

    /** Parses [body] measured at [nowMs] after a round trip of [latencyMs]. */
    fun parse(body: String, latencyMs: Long, nowMs: Long): Stats? {
        val o = JsonReader.parseObject(body) ?: return null
        val sensors = o.obj("sensors")?.let(SensorParser::sensors)
        return Stats(
            host = Untrusted.text(o.str("host"), MAX_HOST).ifEmpty { DEFAULT_HOST },
            cpu = pct(o, "cpu") ?: 0.0,
            ram = pct(o, "ram") ?: 0.0,
            ramUsedGb = Untrusted.clamp(o.num("ram_used_gb"), 0.0, GB_MAX) ?: 0.0,
            ramTotalGb = Untrusted.clamp(o.num("ram_total_gb"), 0.0, GB_MAX) ?: 0.0,
            disk = pct(o, "disk"),
            battery = Untrusted.clampInt(o.num("battery"), 0, PCT_MAX.toInt()),
            plugged = o.bool("plugged"),
            uptimeS = Untrusted.clampLong(o.num("uptime_s"), 0, SECONDS_MAX) ?: 0,
            claudeTotal = Untrusted.clampInt(o.num("claude_total"), 0, COUNT_MAX) ?: 0,
            claudeActive = Untrusted.clampInt(o.num("claude_active"), 0, COUNT_MAX) ?: 0,
            topProc = Untrusted.text(o.str("top_proc"), MAX_TOP_PROC),
            agentTimeS = Untrusted.clamp(o.num("ts"), 0.0, TS_MAX),
            cores = o.arr("cores")?.items.orEmpty().asSequence()
                .mapNotNull { (it as? Json.Num)?.value?.coerceIn(0.0, PCT_MAX) }.take(MAX_CORES).toList(),
            cpuMhz = Untrusted.clampInt(o.num("cpu_mhz"), 0, MHZ_MAX),
            swap = pct(o, "swap"),
            diskReadMbps = rate(o, "disk_read_mbps"),
            diskWriteMbps = rate(o, "disk_write_mbps"),
            netDownKbps = rate(o, "net_down_kbps"),
            netUpKbps = rate(o, "net_up_kbps"),
            procs = Untrusted.clampInt(o.num("procs"), 0, PROCS_MAX),
            batterySecs = Untrusted.clampLong(o.num("battery_secs"), 0, SECONDS_MAX),
            os = o.str("os")?.let { Untrusted.text(it, MAX_OS) }?.ifEmpty { null },
            top = procs(o.arr("top")),
            topMem = procs(o.arr("top_mem")),
            gpu = o.obj("gpu")?.let(::gpu),
            claude = o.arr("claude")?.items.orEmpty().asSequence()
                .mapNotNull { (it as? Json.Obj)?.let(::session) }.take(MAX_CLAUDE).toList(),
            cpuMhzMax = Untrusted.clampInt(o.num("cpu_mhz_max"), 0, MHZ_MAX)?.takeIf { it > 0 },
            cpuTempC = SensorParser.temp(o.num("cpu_temp_c")) ?: sensors?.cpuTempC,
            coresPhysical = Untrusted.clampInt(o.num("cpu_cores_physical"), 1, COUNT_MAX),
            threads = Untrusted.clampInt(o.num("threads"), 0, PROCS_MAX),
            handles = Untrusted.clampInt(o.num("handles"), 0, HANDLES_MAX),
            wifi = o.obj("wifi")?.let(SensorParser::wifi),
            batteryDetail = o.obj("battery_detail")?.let(SensorParser::battery),
            drives = SensorParser.drives(o.arr("disks")),
            sensors = sensors,
            sensorHelper = SensorParser.helper(o.str("sensor_helper")),
            hwinfo = SensorParser.hwinfo(o.str("hwinfo")),
            latencyMs = latencyMs.coerceAtLeast(0),
            seenAtMs = nowMs,
        )
    }

    /** Shown when the agent does not name itself. */
    const val DEFAULT_HOST = "Laptop"

    private fun pct(o: Json.Obj, key: String) = Untrusted.clamp(o.num(key), 0.0, PCT_MAX)

    private fun rate(o: Json.Obj, key: String) = Untrusted.clamp(o.num(key), 0.0, RATE_MAX)

    private fun procs(arr: Json.Arr?): List<Stats.Proc> = arr?.items.orEmpty().asSequence()
        .mapNotNull { it as? Json.Obj }
        .mapNotNull { p ->
            val name = Untrusted.text(p.str("name"), MAX_PROC_NAME)
            if (name.isEmpty()) null
            else Stats.Proc(
                name = name,
                cpu = Untrusted.clamp(p.num("cpu"), 0.0, PCT_MAX * MAX_CORES) ?: 0.0,
                memMb = Untrusted.clampInt(p.num("mem_mb"), 0, MB_MAX) ?: 0,
            )
        }
        .take(MAX_TOP).toList()

    private fun gpu(g: Json.Obj): Stats.Gpu = Stats.Gpu(
        name = Untrusted.text(g.str("name"), MAX_GPU_NAME),
        util = pct(g, "util") ?: 0.0,
        memUsedMb = Untrusted.clampInt(g.num("mem_used_mb"), 0, MB_MAX) ?: 0,
        memTotalMb = Untrusted.clampInt(g.num("mem_total_mb"), 0, MB_MAX) ?: 0,
        tempC = Untrusted.clampInt(g.num("temp_c"), TEMP_MIN, TEMP_MAX),
        powerW = SensorParser.watts(g.num("power_w")),
        powerLimitW = SensorParser.watts(g.num("power_limit_w"))?.takeIf { it > 0.0 },
        clockMhz = Untrusted.clampInt(g.num("clock_mhz"), 0, GPU_MHZ_MAX),
        clockMaxMhz = Untrusted.clampInt(g.num("clock_max_mhz"), 0, GPU_MHZ_MAX)?.takeIf { it > 0 },
        throttle = SensorParser.throttle(g.arr("throttle")),
        pstate = g.str("pstate")?.takeIf { PSTATE.matches(it) },
    )

    private fun session(s: Json.Obj): Stats.ClaudeSession? {
        val project = Untrusted.text(s.str("project"), MAX_PROJECT)
        if (project.isEmpty()) return null
        return Stats.ClaudeSession(
            project = project,
            working = s.bool("working") ?: false,
            idleS = Untrusted.clampLong(s.num("idle_s"), 0, SECONDS_MAX) ?: 0,
        )
    }
}
