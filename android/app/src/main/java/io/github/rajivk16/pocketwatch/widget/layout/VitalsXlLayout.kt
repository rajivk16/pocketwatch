package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.ui.state.Conditions
import io.github.rajivk16.pocketwatch.ui.state.Headline
import io.github.rajivk16.pocketwatch.ui.state.Pulses
import io.github.rajivk16.pocketwatch.ui.state.Statuses
import io.github.rajivk16.pocketwatch.widget.kit.Align
import io.github.rajivk16.pocketwatch.widget.kit.Box
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.Icon
import io.github.rajivk16.pocketwatch.widget.kit.Prim
import io.github.rajivk16.pocketwatch.widget.kit.Rect
import io.github.rajivk16.pocketwatch.widget.kit.Shape
import io.github.rajivk16.pocketwatch.widget.kit.Sym
import io.github.rajivk16.pocketwatch.widget.kit.Tint
import io.github.rajivk16.pocketwatch.widget.kit.Type
import io.github.rajivk16.pocketwatch.widget.options.Density
import kotlin.math.roundToInt

/**
 * Vitals XL (4x4): the laptop's *pulse* (the Live tab's hero: a shape with the processor load inside), the
 * verdict in words with the clock, then memory and GPU tiles (the GPU's temperature and draw under its figure), a
 * grid of readings (processor temperature, fan, package power, battery, network, disk, uptime), per-core columns
 * and the top processes.
 *
 * Bands, in the order they give way when the widget is shorter: the processes, the readings' second row, the
 * cores, the readings' first row, then the tiles. The hero always leads. Compact density drops the processes and
 * the second row. Every reading shows only when the agent reports it.
 */
object VitalsXlLayout : WidgetLayout {
    private const val HERO_MIN = 84f
    private const val HERO_MAX = 132f
    private const val TILES_MIN = 64f
    private const val TILES_MAX = 108f
    private const val CORES_MIN = 24f
    private const val CORES_MAX = 56f
    private const val PROC_ROW = 20f
    private const val TILES_PRIORITY = 40
    private const val CORES_PRIORITY = 30
    private const val PROCS_PRIORITY = 20
    private const val MAX_PROCS = 3
    private const val READINGS_PRIORITY = 35
    private const val READINGS2_PRIORITY = 25
    private const val READ_ROW = 36f
    private const val READ_ROW_GAP = 8f
    private const val CELL_MIN_W = 72f
    private const val MAX_COLS = 4
    private const val CELL_ICON = 14f
    private const val CELL_ICON_GAP = 4f
    private const val CELL_LINE_GAP = 6f
    private const val VALUE_MIN = 13f
    private const val HOT_TEMP_C = 85
    private const val LOW_BATTERY = 15
    private const val CORE_GAP = 3f
    private const val CORE_W = 8f

    override fun compose(scene: Scene, frame: Frame, env: Env): DisplayList {
        val c = Card(scene, frame, env)
        val s = c.stats
        val title = s?.host ?: c.word(Word.TITLE_DEFAULT)
        if (c.needsPoster || s == null) return c.build(c.poster(title, Sym.LAPTOP))
        val top = c.header(title, Sym.LAPTOP)
        val detailed = scene.options.density == Density.DETAILED
        val cells = cells(c, s)
        val cols = (c.innerW / CELL_MIN_W).toInt().coerceIn(2, MAX_COLS)
        // Every band after the hero is set apart by a divider in the middle of its gap (DESIGN "One surface").
        val ruled = Card.RULE_GAP * 2 + Card.RULE
        val bands = buildList {
            add(Band("hero", HERO_MIN, HERO_MAX))
            // The columns take their natural height (numeral under its label), never more.
            val natW = (c.innerW - Card.COL_GAP) / 2f
            val natural = Tiles.of(c, s).maxOf { Tiles.naturalHeight(c, it, natW) }.coerceIn(TILES_MIN, TILES_MAX)
            add(Band("tiles", TILES_MIN, natural, TILES_PRIORITY, ruled))
            if (cells.isNotEmpty()) {
                add(Band("readings", READ_ROW, priority = READINGS_PRIORITY, gap = ruled))
                // The second row sits straight under the first (a row gap, no slack).
                if (detailed && cells.size > cols) add(Band("readings2", READ_ROW, priority = READINGS2_PRIORITY, gap = READ_ROW_GAP, slack = 0f))
            }
            if (s.cores.isNotEmpty()) add(Band("cores", CORES_MIN, CORES_MAX, CORES_PRIORITY, ruled))
            if (detailed && s.top.isNotEmpty()) add(Band("procs", PROC_ROW * 2, PROC_ROW * minOf(MAX_PROCS, s.top.size), PROCS_PRIORITY, ruled, slack = 0f))
        }
        val spans = Flow.stack(top, frame.h - c.pad, bands, tailSlack = 0f)
        spans["hero"]?.let { hero(c, s, Box(c.pad, it.top, frame.w - c.pad, it.bottom), gridShown = "readings" in spans) }
        spans["tiles"]?.let { sp ->
            val metrics = Tiles.of(c, s)
            val second = s.gpu?.let { g ->
                Metric("gpu", c.word(Word.LBL_GPU), c.word(Word.LBL_GPU), Sym.GPU, g.util, c.scene.view.history.gpu, emptyList(), gpuDetail(g))
            } ?: metrics[0]
            val shown = listOf(metrics[1], second)
            val colW = (c.innerW - Card.COL_GAP) / 2f
            shown.forEachIndexed { i, m ->
                val x = c.pad + i * (colW + Card.COL_GAP)
                Tiles.tile(c, m, Box(x, sp.top, x + colW, sp.bottom), second = i == 0)
            }
            c.vrule("tiles.rule", c.pad + colW + Card.COL_GAP / 2f, sp.top, sp.bottom)
        }
        spans["readings"]?.let { r1 ->
            val bottom = spans["readings2"]?.bottom ?: r1.bottom
            readings(c, cells, cols, Box(c.pad, r1.top, frame.w - c.pad, bottom))
        }
        spans["cores"]?.let { cores(c, s, Box(c.pad, it.top, frame.w - c.pad, it.bottom)) }
        spans["procs"]?.let { procs(c, s, Box(c.pad, it.top, frame.w - c.pad, it.bottom)) }
        for (name in listOf("tiles", "readings", "cores", "procs")) {
            spans[name]?.let { c.rule("$name.above", it.top - Card.RULE_GAP - Card.RULE) }
        }
        return c.build(c.word(Word.CD_VITALS, s.host, Readings.pct(s.cpu), Readings.pct(s.ram)) + c.spokenState())
    }

    /**
     * The pulse: the verdict's shape with the processor load inside, the verdict and its lede beside it. Without
     * the readings grid ([gridShown] false: a small widget) the lede carries the processor's temperature.
     */
    private fun hero(c: Card, s: Stats, box: Box, gridShown: Boolean) {
        val status = Statuses.of(c.scene.view, c.env.nowMs)
        val condition = Conditions.of(s, status)
        val look = Pulses.of(condition)
        val size = box.h
        val shapeBox = Box.of(box.l, box.t, size, size)
        // A still print of a turning shape: each print shows it a little further round, at the Live tab's speed.
        val rotation = look.turnMs?.let { (c.env.nowMs % it).toFloat() / it * FULL_TURN } ?: 0f
        val silhouette = look.silhouette ?: io.github.rajivk16.pocketwatch.ui.state.Pulses.LIVE
        val text = Readings.pct(s.cpu)
        val numSize = minOf(c.numeralSize(text, "%", size * 0.62f, size * 0.42f), size * 0.42f)
        val (runs, w) = c.numeral(text, "%", 0f, 0f, numSize, Tint(look.content), size)
        val centred = runs.map { it.copy(x = it.x + shapeBox.cx - w / 2f, baseline = shapeBox.cy + numSize * Type.CAP / 2f) }
        c.add("pulse", Shape(silhouette, shapeBox, Tint(look.container), rotation), *centred.toTypedArray())
        val tx = shapeBox.r + Card.GAP * 2
        val tw = box.r - tx
        val headline = c.word(headWord(condition.headline))
        val headType = Type.HEADLINE.at(c.ts.sizeToFit(headline, Type.HEADLINE, tw, HEAD_MAX, HEAD_MIN))
        // The clock beside the load the shape already shows (and the temperature when the grid is not there to
        // show it); the old load line when the agent sends neither.
        val clock = Readings.clock(s.cpuMhz)
        val temp = (s.cpuTempC ?: s.sensors?.cpuTempC)?.let { Readings.temp(it.roundToInt()) }
        val ledes = listOfNotNull(
            if (gridShown) clock?.let { c.word(Word.LEDE_CLOCK, it) } else listOfNotNull(clock, temp).takeIf { it.isNotEmpty() }?.joinToString(" · "),
            clock,
            c.word(Word.LEDE_LOAD, condition.cpu ?: 0, condition.ram ?: 0),
        )
        val lede = ledes.firstOrNull { c.ts.width(it, Type.BODY_SMALL) <= tw } ?: ledes.first()
        val claude = s.claudeActive.takeIf { it > 0 }?.let { c.word(Word.LEDE_CLAUDE, it) }
        val runsText = buildList<Prim> {
            val hy = box.cy - 4f
            // The verdict in plain ink, as in the app: the shape's colour already says when something is wrong.
            c.ts.run(headline, tx, hy, headType, c.text, tw)?.let(::add)
            c.ts.run(lede, tx, hy + c.ts.cap(Type.BODY_SMALL) + 10f, Type.BODY_SMALL, c.label, tw)?.let(::add)
            // Steps down to the smallest label size before it would be cut short.
            claude?.let {
                val type = Type.LABEL_STRONG.at(c.ts.sizeToFit(it, Type.LABEL_STRONG, tw, Type.LABEL_STRONG.size, Type.SMALL.size))
                c.ts.run(it, tx, hy + (c.ts.cap(Type.BODY_SMALL) + 10f) * 2, type, Tint(Role.TERTIARY), tw)?.let(::add)
            }
        }
        c.add(io.github.rajivk16.pocketwatch.widget.kit.Element("verdict", runsText))
    }

    /** One reading in the grid: a symbol and a name (longest version first) over the value. */
    private data class Cell(val sym: Sym, val labels: List<String>, val value: String, val hot: Boolean = false)

    /** The readings the agent sent, most telling first: heat and draw, then battery, network, disk and uptime. */
    private fun cells(c: Card, s: Stats): List<Cell> {
        val temp = (s.cpuTempC ?: s.sensors?.cpuTempC)?.roundToInt()
        val fan = s.sensors?.fanRpm?.maxOrNull()?.takeIf { it > 0 }
        val plugged = s.plugged == true
        val left = s.batterySecs?.takeIf { it > 0 && !plugged }
        val drive = s.drives.firstOrNull()
        return listOfNotNull(
            temp?.let { Cell(Sym.TEMP, listOf(c.word(Word.LBL_CPU_TEMP), c.word(Word.ROW_TEMP)), Readings.temp(it), it >= HOT_TEMP_C) },
            fan?.let { Cell(Sym.FAN, listOf(c.word(Word.LBL_FAN_RPM), c.word(Word.LBL_FAN)), it.toString()) },
            s.sensors?.cpuPackageW?.let { Cell(Sym.BOLT, listOf(c.word(Word.LBL_CPU_POWER), c.word(Word.LBL_POWER)), Readings.watts(it)) },
            s.battery?.let { b ->
                val name = c.word(if (plugged) Word.POWER_PLUGGED else Word.LBL_BATTERY)
                val labels = listOfNotNull(left?.let { c.word(Word.POWER_LEFT, Readings.duration(it)) }, name, c.word(Word.LBL_BATTERY))
                Cell(if (plugged) Sym.CHARGING else Sym.BATTERY, labels.distinct(), "$b%", !plugged && b <= LOW_BATTERY)
            },
            s.netDownKbps?.let { Cell(Sym.DOWN, listOf(c.word(Word.LBL_DOWN)), Readings.rateText(it)) },
            s.netUpKbps?.let { Cell(Sym.UP, listOf(c.word(Word.LBL_UP)), Readings.rateText(it)) },
            (drive?.usedPct ?: s.disk)?.let { pct ->
                val labels = listOfNotNull(drive?.mount?.let { m -> c.word(Word.LBL_DISK) + " " + m }, c.word(Word.LBL_DISK))
                Cell(Sym.DISK, labels, Readings.pct(pct) + "%")
            },
            s.uptimeS.takeIf { it > 0 }?.let { Cell(Sym.SCHEDULE, listOf(c.word(Word.LBL_UPTIME_SHORT)), Readings.duration(it)) },
        )
    }

    /** The GPU tile's detail line, longest first: "64°C · 85 W", "64°C". */
    private fun gpuDetail(g: Stats.Gpu): List<String> {
        val temp = g.tempC?.let(Readings::temp)
        val power = g.powerW?.let(Readings::watts)
        return listOfNotNull(listOfNotNull(temp, power).takeIf { it.size == 2 }?.joinToString(" · "), temp, power)
    }

    /** The readings straight on the card: [cols] cells a row, as many rows as [box] holds. */
    private fun readings(c: Card, cells: List<Cell>, cols: Int, box: Box) {
        val inner = box
        val rows = ((inner.h + READ_ROW_GAP + 1f) / (READ_ROW + READ_ROW_GAP)).toInt().coerceAtLeast(1)
        val shown = cells.take(rows * cols)
        val usedCols = minOf(cols, shown.size)
        val cw = inner.w / usedCols
        val labelCap = c.ts.cap(Type.SMALL)
        val w = cw - Card.GAP
        // One value size for the whole grid (the size the longest value fits at): a grid of equals, not a ransom note.
        val valueSize = shown.minOf { c.ts.sizeToFit(it.value, Type.HEADLINE, w, Type.HEADLINE.size, VALUE_MIN) }
        val valueType = Type.HEADLINE.at(valueSize)
        val block = labelCap + CELL_LINE_GAP + c.ts.cap(valueType)
        shown.forEachIndexed { i, cell ->
            val x = inner.l + (i % usedCols) * cw
            val top = inner.t + (i / usedCols) * (READ_ROW + READ_ROW_GAP)
            val labelBase = top + (READ_ROW - block) / 2f + labelCap
            val textX = x + CELL_ICON + CELL_ICON_GAP
            val room = x + w - textX
            val label = cell.labels.firstOrNull { c.ts.width(it, Type.SMALL) <= room } ?: cell.labels.last()
            c.add(
                "reading$i",
                Icon(cell.sym, Box.of(x, labelBase - labelCap / 2f - CELL_ICON / 2f, CELL_ICON, CELL_ICON), c.label),
                c.ts.run(label, textX, labelBase, Type.SMALL, c.label, room),
                c.ts.run(cell.value, x, labelBase + CELL_LINE_GAP + c.ts.cap(valueType), valueType, if (cell.hot) c.figure(true) else c.text, w, figures = true),
            )
        }
    }

    /** One rounded column per core, its height the core's load, straight on the card. */
    private fun cores(c: Card, s: Stats, box: Box) {
        val inner = box
        val n = s.cores.size
        // Slim pills spread across the tile (as in the app): a core is a reading, not a block.
        val w = minOf(CORE_W, (inner.w - CORE_GAP * (n - 1)) / n).coerceAtLeast(1f)
        val step = if (n > 1) (inner.w - w) / (n - 1) else 0f
        val prims = s.cores.mapIndexed { i, load ->
            val x = inner.l + i * step
            val f = (load / Tiles.PERCENT).toFloat().coerceIn(0f, 1f)
            val h = (inner.h * f).coerceAtLeast(w.coerceAtMost(4f))
            listOf(
                Rect(Box(x, inner.t, x + w, inner.b), c.track(), w / 2f),
                Rect(Box(x, inner.b - h, x + w, inner.b), c.data(Readings.hot(load)), w / 2f),
            )
        }.flatten()
        c.add("cores", *prims.toTypedArray())
    }

    /** The top processes: name, processor share and memory. */
    private fun procs(c: Card, s: Stats, box: Box) {
        val rows = s.top.take(((box.h / PROC_ROW).toInt()).coerceAtMost(MAX_PROCS))
        rows.forEachIndexed { i, p ->
            val base = box.t + PROC_ROW * i + PROC_ROW / 2f + c.ts.cap(Type.LABEL) / 2f
            val mem = Readings.megabytes(p.memMb)
            val cpu = "${p.cpu.roundToInt()}%"
            val memW = c.ts.width(mem, Type.LABEL)
            val cpuW = CPU_COL
            c.add(
                "proc$i",
                c.ts.run(p.name, box.l, base, Type.LABEL_STRONG, c.text, box.w - memW - cpuW - Card.GAP * 2),
                c.ts.run(cpu, box.r - memW - Card.GAP, base, Type.LABEL, Tint(c.accent.main), cpuW, Align.END),
                c.ts.run(mem, box.r, base, Type.LABEL, c.label, memW + 1f, Align.END),
            )
        }
    }

    /** The word for [h]. */
    fun headWord(h: Headline): Word = when (h) {
        Headline.IDLING -> Word.HEAD_IDLING
        Headline.COOL -> Word.HEAD_COOL
        Headline.WARM -> Word.HEAD_WARM
        Headline.HARD -> Word.HEAD_HARD
        Headline.FLAT_OUT -> Word.HEAD_FLAT_OUT
        Headline.HOT -> Word.HEAD_HOT
        Headline.HELD_BACK -> Word.HEAD_HELD_BACK
        Headline.MEMORY -> Word.HEAD_MEMORY
        Headline.BATTERY -> Word.HEAD_BATTERY
        Headline.QUIET -> Word.HEAD_QUIET
        Headline.ASLEEP -> Word.HEAD_ASLEEP
        Headline.OFF_WIFI -> Word.HEAD_OFF_WIFI
        Headline.CONNECTING -> Word.HEAD_CONNECTING
        Headline.REPAIR -> Word.HEAD_REPAIR
        Headline.LOCKED -> Word.HEAD_LOCKED
    }

    private const val FULL_TURN = 360f
    private const val HEAD_MAX = 24f
    private const val HEAD_MIN = 15f
    private const val CPU_COL = 40f
}
