package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.History
import io.github.rajivk16.pocketwatch.model.Stats
import kotlin.math.roundToInt

/**
 * Which readings need a look right now, and why: the "Needs a look" cards that lead the Live screen. Calm
 * readings produce nothing, so a calm laptop shows only the glance grid. Thresholds are design decisions
 * (docs/DESIGN.md "What's unusual leads"); a busy CPU must stay busy for [BUSY_SAMPLES] polls (30 s at the
 * live rate) so a compile spike does not raise a card.
 */
object Attention {
    enum class Concern { BATTERY_LOW, HOT, GPU_THROTTLED, GPU_HOT, RAM_FULL, DISK_FULL, CPU_BUSY }

    /** One card: what, the figure to show big, the likely cause, and the recent samples for its spark. */
    data class Look(val concern: Concern, val figure: String, val cause: String?, val series: List<Double>)

    const val HOT_C = 85.0
    const val GPU_HOT_C = 83
    const val BUSY_PCT = 85.0
    const val BUSY_SAMPLES = 30
    const val RAM_PCT = 90.0
    const val DISK_PCT = 90.0
    const val BATTERY_PCT = 15
    private val THROTTLE_ALARMS = setOf("thermal", "hw-thermal", "power-brake", "hw")
    private const val SPARK = 120

    fun of(s: Stats, h: History): List<Look> {
        val out = mutableListOf<Look>()
        val busiest = s.top.firstOrNull()?.name
        if (s.battery != null && s.battery <= BATTERY_PCT && s.plugged == false) {
            val left = s.batterySecs?.takeIf { it > 0 }?.let { "${(it / 60).coerceAtLeast(1)} min left" }
            out += Look(Concern.BATTERY_LOW, "${s.battery} %", left, emptyList())
        }
        val temp = s.cpuTempC ?: s.sensors?.cpuTempC
        if (temp != null && temp >= HOT_C) out += Look(Concern.HOT, "${temp.roundToInt()} °C", busiest, h.cpu.takeLast(SPARK))
        s.gpu?.let { g ->
            val alarms = g.throttle.filter { it in THROTTLE_ALARMS }
            when {
                alarms.isNotEmpty() -> out += Look(Concern.GPU_THROTTLED, "${g.util.roundToInt()} %", alarms.joinToString(", "), h.gpu.takeLast(SPARK))
                g.tempC != null && g.tempC >= GPU_HOT_C -> out += Look(Concern.GPU_HOT, "${g.tempC} °C", g.name, h.gpuTemp.takeLast(SPARK))
                else -> Unit
            }
        }
        if (s.ram >= RAM_PCT) out += Look(Concern.RAM_FULL, "${s.ram.roundToInt()} %", s.topMem.firstOrNull()?.name, h.ram.takeLast(SPARK))
        s.drives.maxByOrNull { it.usedPct }?.takeIf { it.usedPct >= DISK_PCT }?.let { d ->
            out += Look(Concern.DISK_FULL, "${d.usedPct.roundToInt()} %", "${d.mount} · ${d.freeGb.roundToInt()} GB free", emptyList())
        }
        val recent = h.cpu.takeLast(BUSY_SAMPLES)
        if (s.cpu >= BUSY_PCT && recent.size >= BUSY_SAMPLES && recent.all { it >= BUSY_PCT }) {
            out += Look(Concern.CPU_BUSY, "${s.cpu.roundToInt()} %", busiest, h.cpu.takeLast(SPARK))
        }
        return out.sortedBy { it.concern.ordinal }
    }
}
