package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.core.Format
import io.github.rajivk16.pocketwatch.data.LaptopView
import io.github.rajivk16.pocketwatch.model.Stats
import java.util.Locale

/** A percentage with its recent history (oldest first), for a numeral, a gauge and a sparkline. */
data class Meter(val percent: Double, val history: List<Double>)

/** Processor: load plus clock speed and process count when the agent sends them. */
data class CpuLine(val meter: Meter, val ghz: String?, val procs: Int?)

/** Memory: load plus used and total ("9.8 GB", "16 GB") and swap when sent. */
data class RamLine(val meter: Meter, val used: String, val total: String, val swap: Double?)

/** The GPU, if the laptop has one the agent can read. */
data class GpuLine(val name: String, val meter: Meter, val tempC: Int?, val used: String, val total: String)

/** Network rates as text ("1.2 MB/s") and histories in kbps for the dual sparkline. */
data class NetLine(val down: String, val up: String, val downKbps: List<Double>, val upKbps: List<Double>)

/** Disk fill and transfer rates (rates null when the agent does not send them); [writeBusier] picks the one to quote. */
data class DiskLine(val percent: Double?, val read: String?, val write: String?, val writeBusier: Boolean = false)

/** Battery and uptime. [percent] is null on a desktop. */
data class PowerLine(val percent: Int?, val plugged: Boolean?, val left: String?, val uptime: String)

/** The Claude Code sessions: [working] of [open], and the list (working first, as the agent sends it). */
data class ClaudeLine(val working: Int, val open: Int, val sessions: List<SessionRow>)

/** One session row: project, working or idle for [idle] ("4 min"). */
data class SessionRow(val project: String, val working: Boolean, val idle: String)

/** One process row: name, CPU percent and memory ("1.8 GB"). */
data class ProcRow(val name: String, val cpu: Double, val memory: String)

/** Everything the Live tab prints when there is a reading. */
data class Dashboard(
    val host: String,
    val os: String?,
    val cpu: CpuLine,
    val ram: RamLine,
    val gpu: GpuLine?,
    val net: NetLine?,
    val disk: DiskLine?,
    val power: PowerLine,
    val cores: List<Double>,
    val top: List<ProcRow>,
    val claude: ClaudeLine,
    val latencyMs: Long,
    val uptimeS: Long? = null,
    /** The 4.1 sensors (empty for an older agent). */
    val sensors: SensorPanel = SensorPanel(null, null, null, null, emptyList(), emptyList(), null),
)

/** The Live tab: a [dashboard] when any reading exists (printed muted unless [status] is fresh), else a poster. */
data class LiveModel(val status: Status, val dashboard: Dashboard?) {
    /** True when the tab shows a poster for [status] instead of numbers. */
    val poster: Boolean get() = dashboard == null
}

/** Pure mapping from the repository's view to [LiveModel]. */
object LiveModels {
    private const val MHZ_PER_GHZ = 1000.0
    private const val MAX_TOP = 3
    private const val MAX_SESSIONS = 5
    private const val MS_PER_S = 1000L

    /** The Live tab for [view] at [nowMs]. */
    fun of(view: LaptopView, nowMs: Long): LiveModel {
        val status = Statuses.of(view, nowMs)
        // Repair and unpaired states print a poster even with old numbers: the numbers are not the news.
        val s = view.stats?.takeIf { status.kind != StatusKind.REPAIR && status.kind != StatusKind.UNPAIRED }
        return LiveModel(status, s?.let { dashboard(it, view) })
    }

    private fun dashboard(s: Stats, view: LaptopView): Dashboard {
        val h = view.history
        return Dashboard(
            host = s.host.ifBlank { view.laptop?.name.orEmpty() },
            os = s.os?.takeIf { it.isNotBlank() },
            cpu = CpuLine(Meter(s.cpu, h.cpu), s.cpuMhz?.let(::ghz), s.procs),
            ram = RamLine(
                Meter(s.ram, h.ram),
                used = gigabytes(s.ramUsedGb),
                total = gigabytes(s.ramTotalGb),
                swap = s.swap,
            ),
            gpu = s.gpu?.let { g ->
                GpuLine(g.name, Meter(g.util, h.gpu), g.tempC, Format.megabytes(g.memUsedMb.toDouble()), Format.megabytes(g.memTotalMb.toDouble()))
            },
            net = if (s.netDownKbps == null && s.netUpKbps == null) null else NetLine(
                down = Format.rateFromKbps(s.netDownKbps ?: 0.0),
                up = Format.rateFromKbps(s.netUpKbps ?: 0.0),
                downKbps = h.netDownKbps,
                upKbps = h.netUpKbps,
            ),
            disk = if (s.disk == null && s.diskReadMbps == null) null else DiskLine(
                s.disk,
                s.diskReadMbps?.let(Format::rateFromMBps),
                s.diskWriteMbps?.let(Format::rateFromMBps),
                writeBusier = (s.diskWriteMbps ?: 0.0) >= (s.diskReadMbps ?: 0.0),
            ),
            power = PowerLine(s.battery, s.plugged, s.batterySecs?.let(Format::duration), Format.duration(s.uptimeS)),
            cores = s.cores,
            top = s.top.take(MAX_TOP).map { ProcRow(it.name, it.cpu, Format.megabytes(it.memMb.toDouble())) },
            claude = ClaudeLine(
                working = s.claudeActive,
                open = s.claudeTotal,
                sessions = s.claude.take(MAX_SESSIONS).map { SessionRow(it.project, it.working, Format.age(it.idleS * MS_PER_S)) },
            ),
            latencyMs = s.latencyMs,
            uptimeS = s.uptimeS,
            sensors = SensorFacts.panel(s),
        )
    }

    /** "3.4" GHz from MHz. */
    fun ghz(mhz: Int): String = String.format(Locale.ROOT, "%.1f", mhz / MHZ_PER_GHZ)

    /** "9.8 GB" from gigabytes (the agent's `ram_*_gb`, binary GB). */
    fun gigabytes(gb: Double): String = Format.megabytes(gb * MB_PER_GB)

    private const val MB_PER_GB = 1024.0
}
