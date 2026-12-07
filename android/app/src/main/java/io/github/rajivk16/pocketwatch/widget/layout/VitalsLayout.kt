package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.widget.kit.Box
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.Icon
import io.github.rajivk16.pocketwatch.widget.kit.Prim
import io.github.rajivk16.pocketwatch.widget.kit.Sym
import io.github.rajivk16.pocketwatch.widget.kit.Tint
import io.github.rajivk16.pocketwatch.widget.kit.Type
import io.github.rajivk16.pocketwatch.widget.options.Density
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle
import kotlin.math.roundToInt

/** One figure of a metric tile: label, symbol, percentage, history and detail rows (label to value versions). */
data class Metric(
    val key: String,
    val label: String,
    val short: String,
    val sym: Sym,
    val value: Double?,
    val history: List<Double>,
    val rows: List<Pair<String, List<String>>>,
    /** The line under the numeral, longest version first ("3.4 GHz · 61°C", then "3.4 GHz"). */
    val detail: List<String> = emptyList(),
)

/** The metric tiles of the Vitals widgets: processor and memory, each a tile with label, numeral, gauge and trace. */
object Tiles {
    private const val LABEL_ICON = 16f
    private const val RING_SHARE = 0.46f
    private const val MAX_FIGURE = 72f
    private const val FIGURE_GAP = 8f
    private const val BAR_GAP = 8f
    private const val SPARK_GAP = 12f
    private const val SPARK_MIN_W = 44f
    private const val SPARK_MAX_W = 120f
    private const val SPARK_MIN_H = 18f
    private const val SPARK_FROM_W = 120f
    private const val FIGURE_SHARE = 0.62f
    private const val ROW_H = 18f
    private const val ROW_BELOW_H = 64f
    private const val TIGHT_FULL_BAR = 44f
    private const val MIN_LEFT_W = 56f
    private const val MIN_RING = 36f
    private const val ICON_GAP = 6f
    private const val MIN_FIGURE = 14f
    private const val ROW_FIGURE_SHARE = 0.55f
    private const val NAMED_ROW_W = 100f
    private const val UNIT_CAP = 0.42f
    private const val SLIM_BAR_H = 4f
    private const val ROW_BAR_FROM = 30f
    private const val ROW_BAR_GAP = 6f
    private const val DETAIL_H = 20f
    private const val DETAIL_FROM = 30f

    /** Processor and memory from [s]. */
    fun of(c: Card, s: Stats): List<Metric> {
        val h = c.scene.view.history
        val cpuRows = listOfNotNull(
            Readings.clock(s.cpuMhz)?.let { c.word(Word.ROW_CLOCK) to listOf(it) },
            s.cpuTempC?.let { c.word(Word.ROW_TEMP) to listOf(Readings.temp(it.roundToInt())) },
            s.procs?.let { c.word(Word.ROW_PROCS) to listOf(it.toString()) },
            s.topProc.takeIf { it.isNotBlank() }?.let { c.word(Word.ROW_TOP) to listOf(it) },
        )
        val ramRows = listOfNotNull(
            Readings.memory(s)?.let { c.word(Word.ROW_USED) to listOf(it, Readings.memoryShort(s)) },
            s.swap?.let { c.word(Word.ROW_SWAP) to listOf(Readings.pct(it) + "%") },
            s.gpu?.let { c.word(Word.ROW_GPU) to Readings.gpuRow(it) },
            s.wifi?.let { c.word(Word.ROW_WIFI) to Readings.wifiRow(it) },
        )
        val clock = Readings.clock(s.cpuMhz)
        val temp = s.cpuTempC?.let { Readings.temp(it.roundToInt()) }
        val cpuDetail = listOfNotNull(listOfNotNull(clock, temp).takeIf { it.size == 2 }?.joinToString(" · "), clock, temp)
        val ramDetail = listOfNotNull(Readings.memory(s), Readings.memoryShort(s).takeIf { s.ramTotalGb > 0 })
        return listOf(
            Metric("cpu", c.word(Word.LBL_PROCESSOR), c.word(Word.LBL_CPU), Sym.CPU, s.cpu, h.cpu, cpuRows, cpuDetail),
            Metric("ram", c.word(Word.LBL_MEMORY), c.word(Word.LBL_RAM), Sym.RAM, s.ram, h.ram, ramRows, ramDetail),
        )
    }

    /**
     * One metric as a column in [box], straight on the card (DESIGN "One surface"): the symbol and label, the
     * numeral as large as the room allows, one linear gauge under it (wavy while busy) and the detail line at the
     * bottom. A sparkline joins beside the numeral when the numeral leaves it room; the RING style puts a ring
     * there instead of the bar. [second] tints the gauge in the accent's second role (memory beside the processor).
     */
    fun tile(c: Card, m: Metric, box: Box, second: Boolean) {
        val hot = Readings.hot(m.value)
        val text = Readings.pct(m.value)
        if (box.h < ROW_BELOW_H) {
            row(c, m, box, text, hot, second)
            return
        }
        val ringStyle = c.scene.options.gauge == GaugeStyle.RING
        // Label row: symbol and name (the short name, or no symbol, when narrow).
        val withIcon = box.w >= LABEL_ICON + ICON_GAP + c.ts.width(m.short, Type.LABEL)
        val textX = box.l + if (withIcon) LABEL_ICON + ICON_GAP else 0f
        val room = box.r - textX
        val labelText = if (c.ts.width(m.label, Type.LABEL) <= room) m.label else m.short
        val labelBase = box.t + c.ts.cap(Type.LABEL) + 1f
        c.add(
            "${m.key}.label",
            if (withIcon) Icon(m.sym, Box.of(box.l, labelBase - c.ts.cap(Type.LABEL) / 2f - LABEL_ICON / 2f, LABEL_ICON, LABEL_ICON), c.label) else null,
            c.ts.run(labelText, textX, labelBase, Type.LABEL, c.label, room),
        )
        val figureTop = labelBase + FIGURE_GAP
        // The RING style sets a ring at the right of everything under the label; without room for it, the bar.
        var ringSize = if (ringStyle) minOf(box.b - figureTop, box.w * RING_SHARE) else 0f
        if (ringStyle && (box.w - ringSize - Card.GAP < MIN_LEFT_W || ringSize < MIN_RING)) ringSize = 0f
        if (ringSize > 0f) {
            val ring = c.gauge(m.value?.div(PERCENT), Box(box.r - ringSize, box.b - ringSize, box.r, box.b), hot)
            c.add("${m.key}.gauge", if (!second || hot) ring else retint(ring, c.second()))
        }
        val numW = box.w - if (ringSize > 0f) ringSize + Card.GAP else 0f
        // From the bottom up: the detail line, the gauge, then the numeral takes what is left.
        var bottom = box.b
        val detail = m.detail.firstOrNull { c.ts.width(it, Type.BODY_SMALL) <= numW }
        val gaugeH = if (ringSize > 0f) 0f else Card.BAR_H + BAR_GAP
        if (detail != null && bottom - figureTop - DETAIL_H - gaugeH >= DETAIL_FROM) {
            c.add("${m.key}.detail", c.ts.run(detail, box.l, bottom, Type.BODY_SMALL, c.label, numW))
            bottom -= DETAIL_H
        }
        if (ringSize == 0f) {
            val b = c.bar(m.value?.div(PERCENT), Box(box.l, bottom - Card.BAR_H, box.r, bottom), hot)
            c.add("${m.key}.gauge", if (!second || hot) b else retint(b, c.second()))
            bottom -= Card.BAR_H + BAR_GAP
        }
        val figureRoom = (bottom - figureTop).coerceAtLeast(MIN_FIGURE * Type.CAP)
        // A column wide enough for a sparkline keeps a share of its width for it beside the numeral.
        val withSpark = ringSize == 0f && m.history.size > 1 && box.w >= SPARK_FROM_W
        val sizeW = if (withSpark) numW * FIGURE_SHARE else numW
        val size = minOf(c.numeralSize(text, "%", sizeW, MAX_FIGURE), figureRoom / Type.CAP).coerceAtLeast(MIN_FIGURE)
        val (runs, w) = c.numeral(text, "%", box.l, bottom, size, c.figure(hot), numW)
        c.add("${m.key}.numeral", *runs.toTypedArray())
        // The sparkline beside the numeral, on the same band, when the numeral leaves it a useful width.
        val spare = box.r - (box.l + w + SPARK_GAP)
        val figureH = size * Type.CAP
        if (withSpark && spare >= SPARK_MIN_W && figureH >= SPARK_MIN_H) {
            val sb = Box(box.r - minOf(spare, SPARK_MAX_W), bottom - figureH, box.r, bottom)
            c.add("${m.key}.spark", c.spark(m.history, sb, c.scene.options.window.seconds, PERCENT, if (second && !hot) c.second() else c.data(hot)))
        }
    }

    /**
     * A short column (the v5.1 arrangement): the numeral at the left as large as the height allows, the short name
     * at the right on the numeral's cap line (or the symbol, when the name does not fit), the gauge under both.
     */
    private fun row(c: Card, m: Metric, box: Box, text: String, hot: Boolean, second: Boolean) {
        val withBar = box.h >= ROW_BAR_FROM
        val barH = if (box.h >= TIGHT_FULL_BAR) Card.BAR_H else SLIM_BAR_H
        val inner = if (withBar) Box(box.l, box.t, box.r, box.b - barH - ROW_BAR_GAP) else box
        if (withBar) {
            val b = c.bar(m.value?.div(PERCENT), Box(box.l, box.b - barH, box.r, box.b), hot, wavy = barH == Card.BAR_H && c.busy(m.value?.div(PERCENT)))
            c.add("${m.key}.gauge", if (!second || hot) b else retint(b, c.second()))
        }
        val nameW = c.ts.width(m.short, Type.LABEL)
        // Narrow columns name the reading by its symbol: the numeral keeps the width.
        val named = box.w >= NAMED_ROW_W && nameW <= inner.w * (1f - ROW_FIGURE_SHARE)
        // A name takes its width beside the numeral; the symbol instead sits over the small unit, so the numeral
        // keeps the whole width (and the symbol stays out when the figure reaches under it).
        val numW = if (named) inner.w - nameW - Card.GAP else inner.w
        val size = minOf(c.numeralSize(text, "%", numW, MAX_FIGURE), inner.h / Type.CAP).coerceAtLeast(MIN_FIGURE)
        val (runs, _) = c.numeral(text, "%", inner.l, inner.b, size, c.figure(hot), numW)
        c.add("${m.key}.numeral", *runs.toTypedArray())
        val capTop = inner.b - size * Type.CAP
        val figureR = runs.firstOrNull()?.let { it.x + it.width } ?: inner.l
        if (named) {
            c.add("${m.key}.label", c.ts.run(m.short, inner.r, capTop + c.ts.cap(Type.LABEL), Type.LABEL, c.label, nameW + 1f, io.github.rajivk16.pocketwatch.widget.kit.Align.END))
        } else if (figureR + ICON_GAP <= inner.r - LABEL_ICON && capTop + LABEL_ICON <= inner.b - size * Type.CAP * UNIT_CAP) {
            c.add("${m.key}.label", Icon(m.sym, Box.of(inner.r - LABEL_ICON, capTop, LABEL_ICON, LABEL_ICON), c.label))
        }
    }

    /** Detail rows of [m] in [box]: label at the left, the longest value version that fits at the right. */
    fun rows(c: Card, m: Metric, box: Box) {
        val n = (box.h / ROW_H).toInt().coerceAtMost(m.rows.size)
        for (i in 0 until n) {
            val (label, versions) = m.rows[i]
            val base = box.t + ROW_H * i + ROW_H / 2f + c.ts.cap(Type.LABEL) / 2f
            val lw = c.ts.width(label, Type.LABEL)
            val value = versions.firstOrNull { c.ts.width(it, Type.LABEL_STRONG) <= box.w - lw - Card.GAP } ?: continue
            c.add(
                "${m.key}.row$i",
                c.ts.run(label, box.l, base, Type.LABEL, c.label, lw + 1f),
                c.ts.run(value, box.r, base, Type.LABEL_STRONG, c.text, box.w - lw - Card.GAP, io.github.rajivk16.pocketwatch.widget.kit.Align.END),
            )
        }
    }

    /**
     * The height a column of [m] wants at width [w]: label, the numeral at the size the width allows, the gauge and
     * the detail line. A band no taller than this keeps the numeral under its label instead of adrift in space.
     */
    fun naturalHeight(c: Card, m: Metric, w: Float): Float {
        val text = Readings.pct(m.value)
        val withSpark = m.history.size > 1 && w >= SPARK_FROM_W
        val size = c.numeralSize(text, "%", if (withSpark) w * FIGURE_SHARE else w, MAX_FIGURE)
        return c.ts.cap(Type.LABEL) + 1f + FIGURE_GAP + size * Type.CAP + BAR_GAP + Card.BAR_H + (if (m.detail.isNotEmpty()) DETAIL_H else 0f)
    }

    /** How tall [n] detail rows are. */
    fun rowsHeight(n: Int): Float = ROW_H * n

    /** Facts for the bottom row: Claude sessions, disk and battery. */
    fun facts(c: Card, s: Stats): List<Pair<Sym, String>> = listOfNotNull(
        Sym.CLAUDE to if (s.claudeTotal == 0) c.word(Word.FOOT_CLAUDE_NONE) else c.word(Word.FOOT_CLAUDE, s.claudeActive, s.claudeTotal),
        s.disk?.let { Sym.DISK to c.word(Word.FOOT_DISK, Readings.pct(it)) },
        s.battery?.let { (if (s.plugged == true) Sym.CHARGING else Sym.BATTERY) to c.word(Word.FOOT_BATTERY, it) },
    )

    private fun retint(p: Prim, t: Tint): Prim = when (p) {
        is io.github.rajivk16.pocketwatch.widget.kit.Ring -> p.copy(tint = t)
        is io.github.rajivk16.pocketwatch.widget.kit.Bar -> p.copy(tint = t)
        else -> p
    }

    /** Percent scale. */
    const val PERCENT = 100.0
}

/**
 * Vitals (4x2, resizes to 4x3): host and status; processor and memory as two tiles with numerals, gauges and
 * (when tall enough) sparklines; a row of facts (Claude, disk, battery).
 *
 * Breakpoints:
 * - width < 200: the tiles stack.
 * - height under about 150: tiles only (the facts give way first).
 * - height 250 and up (4x3, detailed): + detail rows under each tile (clock, processes, top process; used
 *   memory, swap, GPU, Wi-Fi).
 * Compact density keeps the tiles only and gives them the room.
 */
object VitalsLayout : WidgetLayout {
    private const val STACK_BELOW_W = 200f
    private const val TILE_MIN = 64f
    private const val TILE_MAX = 132f
    private const val STACKED_TILE_MIN = 52f
    private const val FACTS_PRIORITY = 20
    private const val ROWS_PRIORITY = 10
    private const val ROWS_MIN = 2
    private const val SMALL_COL_GAP = 16f

    override fun compose(scene: Scene, frame: Frame, env: Env): DisplayList {
        val c = Card(scene, frame, env)
        val s = c.stats
        val title = s?.host ?: c.word(Word.TITLE_DEFAULT)
        if (c.needsPoster || s == null) return c.build(c.poster(title, Sym.LAPTOP))
        val top = c.header(title, Sym.LAPTOP)
        val metrics = Tiles.of(c, s)
        // Narrow widgets stack the columns, but only when both fit one above the other.
        val stacked = frame.w < STACK_BELOW_W && frame.h - c.pad - top >= STACKED_TILE_MIN * 2 + Card.RULE_GAP * 2
        // Small widgets close the columns up a little; both columns share one natural height.
        val colGap = if (c.small) SMALL_COL_GAP else Card.COL_GAP
        val colW = (c.innerW - colGap) / 2f
        val natural = metrics.maxOf { Tiles.naturalHeight(c, it, if (stacked) c.innerW else colW) }.coerceIn(TILE_MIN, TILE_MAX)
        val detailed = scene.options.density == Density.DETAILED
        val rowsN = metrics.maxOf { it.rows.size }
        val bands = buildList {
            if (stacked) {
                add(Band("tile0", STACKED_TILE_MIN, natural, slack = 0f))
                add(Band("tile1", STACKED_TILE_MIN, natural, gap = Card.RULE_GAP * 2 + Card.RULE, slack = 0f))
            } else {
                add(Band("tiles", TILE_MIN.coerceAtMost(natural), natural, slack = 0f))
            }
            if (detailed && !stacked && rowsN > 0) {
                add(Band("rows", Tiles.rowsHeight(ROWS_MIN), Tiles.rowsHeight(rowsN), ROWS_PRIORITY, Card.RULE_GAP * 2, slack = 0f))
            }
            // Content sits under the header; what is left goes above the footer, which keeps to the bottom edge.
            if (detailed) add(Band("facts", Card.FOOTER_H, priority = FACTS_PRIORITY, gap = Card.RULE_GAP, slack = 1f))
        }
        val spans = Flow.stack(top, frame.h - c.pad, bands, tailSlack = 0f)
        if (stacked) {
            metrics.forEachIndexed { i, m -> spans["tile$i"]?.let { Tiles.tile(c, m, Box(c.pad, it.top, frame.w - c.pad, it.bottom), second = i == 1) } }
            spans["tile1"]?.let { c.rule("mid.rule", it.top - Card.RULE_GAP - Card.RULE) }
        } else {
            spans["tiles"]?.let { sp ->
                metrics.forEachIndexed { i, m ->
                    val x = c.pad + i * (colW + colGap)
                    Tiles.tile(c, m, Box(x, sp.top, x + colW, sp.bottom), second = i == 1)
                }
                val bottom = spans["rows"]?.bottom ?: sp.bottom
                c.vrule("mid.rule", c.pad + colW + colGap / 2f, sp.top, bottom)
            }
            spans["rows"]?.let { sp ->
                metrics.forEachIndexed { i, m ->
                    val x = c.pad + i * (colW + colGap)
                    Tiles.rows(c, m, Box(x, sp.top, x + colW, sp.bottom))
                }
            }
        }
        spans["facts"]?.let { c.footer(Tiles.facts(c, s).map { it.second }, it.bottom) }
        val description = c.word(Word.CD_VITALS, s.host, Readings.pct(s.cpu), Readings.pct(s.ram)) + c.spokenState()
        return c.build(description)
    }
}
