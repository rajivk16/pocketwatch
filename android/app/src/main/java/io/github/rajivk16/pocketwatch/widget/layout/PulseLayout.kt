package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.widget.kit.Align
import io.github.rajivk16.pocketwatch.widget.kit.Box
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.Icon
import io.github.rajivk16.pocketwatch.widget.kit.Sym
import io.github.rajivk16.pocketwatch.widget.kit.Tint
import io.github.rajivk16.pocketwatch.widget.kit.Type
import io.github.rajivk16.pocketwatch.widget.options.Figure
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle
import kotlin.math.roundToInt

/**
 * Pulse (2x1 / 1x1): one big figure (processor, memory, GPU, battery, disk, GPU temperature or power, Wi-Fi) with
 * its history as a filled sparkline, or a gauge for figures without history (battery, disk).
 *
 * Breakpoints:
 * - wide (width >= 1.5 x height): label row, then the numeral at the left with the trace beside it.
 * - otherwise stacked: label row, numeral, trace under it.
 * - a sub line (clock speed, memory used, GPU temperature, time left) joins when there is height for it.
 */
object PulseLayout : WidgetLayout {
    private const val PCT = "%"
    private const val WIDE_RATIO = 1.5f
    private const val LABELS_FROM_H = 70f
    private const val NUMERAL_SHARE = 0.52f
    private const val MAX_FIGURE = 72f
    private const val MIN_FIGURE_ROOM = 18f
    private const val TRACE_MIN = 14f
    private const val TRACE_MAX = 44f
    private const val ICON = 16f
    private const val TRACE_PRIORITY = 30
    private const val SUB_PRIORITY = 10
    private const val RANGE_PRIORITY = 5
    private const val RANGE_FROM_H = 150f
    private const val LOW_BATTERY = 15.0
    private const val HOT_GPU_C = 85
    private const val DEGREES = "°C"
    private const val WATTS = "W"
    private const val PERCENT = 100.0

    /** The figure being shown, resolved from the stats. */
    private data class Shown(
        val label: String,
        val sym: Sym,
        val value: Double?,
        val history: List<Double>?,
        val sub: String?,
        val hot: Boolean,
        val text: String = Readings.pct(value),
        val unit: String = PCT,
        /** The gauge's fraction for figures without history. */
        val fraction: Double? = value?.div(PERCENT),
    )

    override fun compose(scene: Scene, frame: Frame, env: Env): DisplayList {
        val c = Card(scene, frame, env)
        val s = c.stats
        val figure = scene.options.figure
        if (c.needsPoster || s == null) return c.build(c.poster(c.word(figureWord(figure)), symOf(figure)))
        val f = shown(c, s, figure)
        val wide = frame.w >= frame.h * WIDE_RATIO
        // The tiniest sizes give the label row's room to the numeral.
        val labels = frame.h >= LABELS_FROM_H
        if (labels) labelRow(c, f)
        val top = if (labels) c.pad + c.ts.cap(Type.LABEL_STRONG) + Card.GAP + 4f else c.pad
        val bottom = frame.h - c.pad
        val numeralW = if (wide) c.innerW * NUMERAL_SHARE else c.innerW
        val numeralW0 = if (wide) c.innerW * NUMERAL_SHARE else c.innerW
        // The range only joins whole (never "Avg 35% · p…").
        val range = range(c, f)?.takeIf { frame.h >= RANGE_FROM_H && c.ts.width(it, Type.LABEL) <= numeralW0 }
        val bands = buildList {
            add(Band("numeral", MIN_FIGURE_ROOM, MAX_FIGURE * Type.CAP, slack = 0f))
            if (!wide) add(Band("trace", TRACE_MIN, TRACE_MAX, TRACE_PRIORITY, Card.GAP))
            if (f.sub != null) add(Band("sub", c.ts.cap(Type.LABEL) + 4f, priority = SUB_PRIORITY, gap = Card.GAP / 2f, slack = 0f))
            if (range != null) add(Band("range", c.ts.cap(Type.LABEL) + 4f, priority = RANGE_PRIORITY, gap = 4f, slack = 0f))
        }
        val stacked = Flow.stack(top, bottom, bands, tailSlack = 1f)
        // Wide: the lines under the numeral sit on the bottom edge, so the trace beside them spans the full height.
        val drop = if (wide) bottom - (listOfNotNull(stacked["range"]?.bottom, stacked["sub"]?.bottom).maxOrNull() ?: bottom) else 0f
        val spans = stacked.mapValues { (k, v) -> if (k == "sub" || k == "range") v.copy(top = v.top + drop) else v }
        val n = spans.getValue("numeral")
        val size = minOf(c.numeralSize(f.text, f.unit, numeralW, MAX_FIGURE), n.height / Type.CAP)
        val (runs, width) = c.numeral(f.text, f.unit, c.pad, n.top + size * Type.CAP, size, c.figure(f.hot), numeralW)
        c.add("numeral", *runs.toTypedArray())
        // Wide: the trace takes the whole right side, down to the last line at the left (no empty bottom).
        val lastLine = listOfNotNull(spans["range"]?.bottom, spans["sub"]?.bottom).maxOrNull() ?: (n.top + size * Type.CAP)
        val trace = if (wide) {
            val textW = maxOf(width, listOfNotNull(f.sub, range).maxOfOrNull { c.ts.width(it, Type.LABEL) } ?: 0f)
            Box(c.pad + minOf(textW, numeralW) + Card.GAP * 2, n.top, frame.w - c.pad, lastLine).takeIf { it.w >= TRACE_MIN * 2 }
        } else {
            spans["trace"]?.let { Box(c.pad, it.top, frame.w - c.pad, it.bottom) }
        }
        trace?.let { trace(c, f, it) }
        val lineW = if (wide) numeralW else c.innerW
        spans["sub"]?.let { sp -> c.add("sub", c.ts.run(f.sub ?: "", c.pad, sp.bottom - 2f, Type.LABEL, c.text, lineW)) }
        spans["range"]?.let { sp -> c.add("range", c.ts.run(range ?: "", c.pad, sp.bottom - 2f, Type.LABEL, c.label, lineW)) }
        val spoken = if (f.unit == PCT) c.word(Word.CD_PULSE, f.label, f.text)
        else c.word(Word.CD_PULSE_VALUE, f.label, if (f.value == null) f.text else f.text + " " + f.unit)
        return c.build(spoken + c.spokenState())
    }

    /** "Avg 46% · peak 78%" over the window, or null without history. */
    private fun range(c: Card, f: Shown): String? {
        val h = f.history?.takeIf { it.size > 1 } ?: return null
        fun fmt(x: Double) = if (f.unit == PCT) Readings.pct(x) + PCT else x.roundToInt().toString() + (if (f.unit == WATTS) " " else "") + f.unit
        return c.word(Word.PULSE_RANGE, fmt(h.average()), fmt(h.max()))
    }

    private fun labelRow(c: Card, f: Shown) {
        val type = Type.LABEL_STRONG
        val base = c.pad + c.ts.cap(type)
        val status = c.ts.run(Stamps.short(c), c.frame.w - c.pad, base, Type.LABEL, if (c.live) Tint(c.accent.main) else Tint(Role.ERROR), c.innerW / 2f, Align.END)
        val room = c.innerW - (status?.width ?: 0f) - Card.GAP - ICON - 4f
        val tint = if (f.hot && c.live) Tint(Role.ERROR) else c.label
        c.add(
            "label",
            Icon(f.sym, Box.of(c.pad, base - c.ts.cap(type) / 2f - ICON / 2f, ICON, ICON), tint),
            c.ts.run(f.label, c.pad + ICON + 4f, base, type, tint, room),
        )
        c.add("status", status)
    }

    private fun trace(c: Card, f: Shown, box: Box) {
        val h = f.history
        if (h != null && h.size > 1) {
            c.add("spark", c.spark(h, box, c.scene.options.window.seconds, PERCENT, c.data(f.hot)))
            return
        }
        // No history: a gauge. Rings sit at the right of the trace box, bars run along its bottom.
        if (c.scene.options.gauge == GaugeStyle.BAR || box.h < TRACE_MAX - 8f) {
            c.add("gauge", c.bar(f.fraction, Box(box.l, box.b - Card.BAR_H, box.r, box.b), f.hot))
        } else {
            c.add("gauge", c.gauge(f.fraction, Box.square(box.r - box.h / 2f, box.cy, box.h), f.hot))
        }
    }

    /** The word naming [f]. */
    fun figureWord(f: Figure): Word = when (f) {
        Figure.CPU -> Word.LBL_CPU
        Figure.RAM -> Word.LBL_RAM
        Figure.GPU -> Word.LBL_GPU
        Figure.BATTERY -> Word.LBL_BATTERY
        Figure.DISK -> Word.LBL_DISK
        Figure.GPU_TEMP -> Word.LBL_GPU_TEMP
        Figure.GPU_POWER -> Word.LBL_GPU_POWER
        Figure.WIFI -> Word.LBL_WIFI
    }

    private fun symOf(f: Figure): Sym = when (f) {
        Figure.CPU -> Sym.CPU
        Figure.RAM -> Sym.RAM
        Figure.GPU -> Sym.GPU
        Figure.BATTERY -> Sym.BATTERY
        Figure.DISK -> Sym.DISK
        Figure.GPU_TEMP -> Sym.TEMP
        Figure.GPU_POWER -> Sym.BOLT
        Figure.WIFI -> Sym.WIFI
    }

    private fun shown(c: Card, s: Stats, figure: Figure): Shown {
        val h = c.scene.view.history
        val label = c.word(figureWord(figure))
        val sym = symOf(figure)
        return when (figure) {
            Figure.CPU -> Shown(label, sym, s.cpu, h.cpu, Readings.clock(s.cpuMhz), Readings.hot(s.cpu))
            Figure.RAM -> Shown(label, sym, s.ram, h.ram, Readings.memory(s), Readings.hot(s.ram))
            Figure.GPU -> s.gpu?.let { g ->
                Shown(label, sym, g.util, h.gpu, g.tempC?.let { c.word(Word.SUB_TEMP, it) } ?: g.name, Readings.hot(g.util))
            } ?: Shown(label, sym, null, null, c.word(Word.SUB_NO_GPU), false)
            Figure.BATTERY -> {
                val v = s.battery?.toDouble()
                val charging = s.plugged == true
                Shown(label, if (charging) Sym.CHARGING else sym, v, null, Power.charge(c, s), v != null && v <= LOW_BATTERY && !charging)
            }
            Figure.DISK -> Shown(label, sym, s.disk, null, s.diskReadMbps?.let { c.word(Word.SUB_DISK_IO, Readings.mbpsText(it)) }, Readings.hot(s.disk))
            Figure.GPU_TEMP -> s.gpu?.tempC?.let { t ->
                Shown(label, sym, t.toDouble(), h.gpuTemp, s.gpu.powerW?.let(Readings::watts), t >= HOT_GPU_C, text = t.toString(), unit = DEGREES, fraction = t / PERCENT)
            } ?: Shown(label, sym, null, null, c.word(Word.SUB_NO_SENSOR), false, unit = DEGREES)
            Figure.GPU_POWER -> s.gpu?.powerW?.let { w ->
                val limit = s.gpu.powerLimitW
                // The trace is the share of the board's limit (or of the busiest watts seen when the limit is unknown).
                val scale = limit ?: (h.gpuPower.maxOrNull() ?: w).coerceAtLeast(1.0)
                val sub = listOfNotNull(s.gpu.tempC?.let(Readings::temp), limit?.let { "/ " + Readings.watts(it) }).joinToString(" ").ifEmpty { null }
                Shown(label, sym, w, h.gpuPower.map { it / scale * PERCENT }, sub, false, text = w.roundToInt().toString(), unit = WATTS, fraction = w / scale)
            } ?: Shown(label, sym, null, null, c.word(Word.SUB_NO_SENSOR), false, unit = WATTS)
            Figure.WIFI -> s.wifi?.let { w ->
                Shown(label, sym, w.signalPct.toDouble(), h.wifi, w.ssid, false)
            } ?: Shown(label, Sym.WIFI_OFF, null, null, c.word(Word.SUB_NO_WIFI), false)
        }
    }
}

/** Battery wording shared by Power and Pulse. */
object Power {
    /** "2h 5m left", "Charging", "Full", "Estimating", or null without a battery. */
    fun charge(c: Card, s: Stats): String? {
        val pct = s.battery ?: return null
        val left = s.batterySecs
        return when {
            s.plugged == true && pct >= FULL -> c.word(Word.POWER_FULL)
            s.plugged == true -> c.word(Word.POWER_CHARGING)
            left != null -> c.word(Word.POWER_LEFT, Readings.duration(left))
            else -> c.word(Word.POWER_ON_BATTERY)
        }
    }

    /** The 4.1 lines shown when there is room: the charge or drain in watts, then the battery's health. */
    fun extras(c: Card, s: Stats): List<String> {
        val d = s.batteryDetail ?: return emptyList()
        return listOfNotNull(Readings.signedWatts(d.rateW), d.healthPct?.let { c.word(Word.POWER_HEALTH, it.roundToInt()) })
    }

    /** True when the battery is low and not charging. */
    fun low(s: Stats): Boolean = (s.battery ?: FULL) <= LOW && s.plugged != true

    private const val FULL = 100
    private const val LOW = 15
}
