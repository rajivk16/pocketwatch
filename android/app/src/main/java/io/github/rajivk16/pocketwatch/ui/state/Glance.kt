package io.github.rajivk16.pocketwatch.ui.state

import androidx.annotation.StringRes
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.core.Format
import io.github.rajivk16.pocketwatch.data.History
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.ui.state.Attention.Concern
import kotlin.math.roundToInt

/**
 * One reading of the "At a glance" grid, and what its detail screen asks the laptop for ([series], a
 * `GET /history` name) and keeps on the phone ([buffer], the live one-second samples). Readings without a
 * series (fans, drive, uptime) show a figure but open nothing.
 */
enum class Readout(val series: String?, val percent: Boolean) {
    CPU("cpu", true),
    RAM("ram", true),
    GPU("gpu", true),
    CPU_TEMP("cpu_temp", false),
    FANS(null, false),
    DRIVE(null, true),
    DOWN("net_down", false),
    UP("net_up", false),
    BATTERY("battery", true),
    UPTIME(null, false);

    /** True when its chart fits the readings' own range (temperatures) instead of starting at zero. */
    val fitted: Boolean get() = this == CPU_TEMP

    /** True when the tile opens a detail screen. */
    val opens: Boolean get() = series != null

    /** The phone's own samples for this reading (one per live poll), or empty. */
    fun buffer(h: History): List<Double> = when (this) {
        CPU -> h.cpu
        RAM -> h.ram
        GPU -> h.gpu
        DOWN -> h.netDownKbps
        UP -> h.netUpKbps
        else -> emptyList()
    }

    companion object {
        /** The reading a "Needs a look" card opens, or null when there is no history to show. */
        fun forConcern(c: Concern): Readout? = when (c) {
            Concern.HOT -> CPU_TEMP
            Concern.CPU_BUSY -> CPU
            Concern.RAM_FULL -> RAM
            Concern.GPU_THROTTLED, Concern.GPU_HOT -> GPU
            Concern.BATTERY_LOW -> BATTERY
            Concern.DISK_FULL -> null
        }
    }
}

/**
 * One tile: the figure (without its unit), the unit, a short note (literal text, or a string resource with one
 * argument), the spark and whether it is in the red.
 */
data class Tile(
    val readout: Readout,
    val value: String,
    val unit: String,
    val note: String?,
    val spark: List<Double>,
    val hot: Boolean,
    @param:StringRes val noteRes: Int? = null,
    val noteArg: String? = null,
)

/** The grid, always in the same order (muscle memory), skipping what this laptop does not report. */
object Glance {
    private const val HOT_PCT = 90.0
    private const val HOT_C = 85.0

    fun of(s: Stats, h: History): List<Tile> = buildList {
        add(Tile(Readout.CPU, s.cpu.roundToInt().toString(), "%", s.top.firstOrNull()?.name, h.cpu, s.cpu >= HOT_PCT))
        add(Tile(Readout.RAM, s.ram.roundToInt().toString(), "%", "${Format.megabytes(s.ramUsedGb * MB_PER_GB)} / ${Format.megabytes(s.ramTotalGb * MB_PER_GB)}", h.ram, s.ram >= HOT_PCT))
        s.gpu?.let { g -> add(Tile(Readout.GPU, g.util.roundToInt().toString(), "%", g.tempC?.let { "$it °C" } ?: g.name, h.gpu, (g.tempC ?: 0) >= Attention.GPU_HOT_C)) }
        (s.cpuTempC ?: s.sensors?.cpuTempC)?.let { t -> add(Tile(Readout.CPU_TEMP, t.roundToInt().toString(), "°C", null, emptyList(), t >= HOT_C)) }
        s.sensors?.fanRpm?.takeIf { it.isNotEmpty() }?.let { f ->
            add(Tile(Readout.FANS, f.max().toString(), "rpm", null, emptyList(), false,
                noteRes = R.string.glance_fans_count.takeIf { f.size > 1 }, noteArg = f.size.toString()))
        }
        val drive = s.drives.maxByOrNull { it.usedPct }
        when {
            drive != null -> add(Tile(Readout.DRIVE, drive.usedPct.roundToInt().toString(), "%", "${drive.mount} · ${drive.freeGb.roundToInt()} GB free", emptyList(), drive.usedPct >= Attention.DISK_PCT))
            s.disk != null -> add(Tile(Readout.DRIVE, s.disk.roundToInt().toString(), "%", null, emptyList(), s.disk >= Attention.DISK_PCT))
        }
        s.netDownKbps?.let { add(Tile(Readout.DOWN, Format.rateFromKbps(it), "", null, h.netDownKbps, false)) }
        s.netUpKbps?.let { add(Tile(Readout.UP, Format.rateFromKbps(it), "", null, h.netUpKbps, false)) }
        s.battery?.let { b ->
            val left = s.batterySecs?.takeIf { it > 0 }?.let(Format::duration)
            val res = when (s.plugged) {
                true -> if (b < FULL) R.string.glance_charging else R.string.live_plugged
                false -> if (left != null) R.string.live_left else R.string.live_on_battery
                null -> null
            }
            add(Tile(Readout.BATTERY, b.toString(), "%", null, emptyList(), b <= Attention.BATTERY_PCT && s.plugged == false,
                noteRes = res, noteArg = left))
        }
        add(Tile(Readout.UPTIME, Format.duration(s.uptimeS), "", null, emptyList(), false))
    }

    private const val MB_PER_GB = 1024.0
    private const val FULL = 100
}
