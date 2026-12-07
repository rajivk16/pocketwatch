package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.LaptopStates
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.widget.kit.Align
import io.github.rajivk16.pocketwatch.widget.kit.Bar
import io.github.rajivk16.pocketwatch.widget.kit.Box
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.Element
import io.github.rajivk16.pocketwatch.widget.kit.Glyphs
import io.github.rajivk16.pocketwatch.widget.kit.Icon
import io.github.rajivk16.pocketwatch.widget.kit.Prim
import io.github.rajivk16.pocketwatch.widget.kit.Rect
import io.github.rajivk16.pocketwatch.widget.kit.Ring
import io.github.rajivk16.pocketwatch.widget.kit.Shape
import io.github.rajivk16.pocketwatch.widget.kit.Spark
import io.github.rajivk16.pocketwatch.widget.kit.Sym
import io.github.rajivk16.pocketwatch.widget.kit.Target
import io.github.rajivk16.pocketwatch.widget.kit.Tint
import io.github.rajivk16.pocketwatch.widget.kit.Type
import io.github.rajivk16.pocketwatch.widget.kit.Typesetter
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle

/**
 * One widget being composed: the M3 card (surface container, the launcher's corner radius), the header (the
 * widget's symbol in its accent, the title, a status pill and a divider under them), dividers, gauges, sparklines,
 * the footer line, the state posters and the colour rules for fresh and stale readings. Each layout creates a card,
 * adds its elements and calls [build].
 *
 * Structure (DESIGN "One surface"): a widget is one surface. Parts are set apart by space and M3 dividers
 * (outline variant, 1 dp), never by boxes inside the card; numerals take the room, one linear gauge sits under
 * each, and the footer is a single line of text.
 *
 * Colour rules (DESIGN "Colour roles"): live data in the widget's accent, trouble in error, stale readings in
 * on-surface-variant over outline gauges; containers are fills only and always carry their paired `on` role.
 */
class Card(val scene: Scene, val frame: Frame, val env: Env) {
    /** Text setting for this card. */
    val ts = Typesetter(env.measurer)

    private val elements = ArrayList<Element>()
    private val targets = ArrayList<Target>()

    /** The laptop state shown. */
    val state: LaptopState get() = scene.view.state

    /** The reading shown (live or last known), or null. */
    val stats: Stats? get() = scene.view.stats

    /** True when the numbers are fresh. */
    val live: Boolean get() = state == LaptopState.LIVE

    /** True for widgets too small for the full header. */
    val small: Boolean = frame.w < SMALL_W || frame.h < SMALL_H

    /** Outer padding: 14 dp on small widgets, 16 dp, 20 dp once the widget is wide and tall enough to breathe. */
    val pad: Float = when {
        small -> PAD_SMALL
        frame.w >= WIDE_W && frame.h >= WIDE_H -> PAD_WIDE
        else -> PAD
    }

    /** Width inside the padding. */
    val innerW: Float get() = frame.w - pad * 2

    /** The card's corner radius. */
    val radius: Float = env.radius.coerceIn(MIN_RADIUS, MAX_RADIUS)

    /** Corner radius of tiles inside the card: M3 optical nesting, outer minus padding. */
    val tileRadius: Float = (radius - pad).coerceAtLeast(MIN_TILE_RADIUS)

    /** The widget's accent. */
    val accent = scene.options.accent

    // ---------------------------------------------------------------- elements

    /** Adds [e] (ignored when null). */
    fun add(e: Element?) {
        if (e != null) elements += e
    }

    /** Adds an element called [name] made of [prims] (nulls dropped; nothing when empty). */
    fun add(name: String, vararg prims: Prim?) {
        val list = prims.filterNotNull()
        if (list.isNotEmpty()) elements += Element(name, list)
    }

    /** Adds a tap target. */
    fun target(t: Target) {
        targets += t
    }

    /** The finished display list, spoken as [description]. */
    fun build(description: String) = DisplayList(frame.w, frame.h, Tint(Role.SURFACE_CONTAINER), radius, elements.toList(), targets.toList(), description)

    // ---------------------------------------------------------------- colours

    /** A figure's colour: on-surface, error when [hot], on-surface-variant when stale. */
    fun figure(hot: Boolean = false) = when {
        !live -> Tint(Role.ON_SURFACE_VARIANT)
        hot -> Tint(Role.ERROR)
        else -> Tint(Role.ON_SURFACE)
    }

    /** Live data (gauges, sparklines, dots): the accent, error when [hot], outline when stale. */
    fun data(hot: Boolean = false) = when {
        !live -> Tint(Role.OUTLINE)
        hot -> Tint(Role.ERROR)
        else -> Tint(accent.main)
    }

    /** The second series of a pair (upload under download, memory beside the processor). */
    fun second() = if (live) Tint(accent.second) else Tint(Role.OUTLINE_VARIANT)

    /** The track under a gauge (M3: secondary container), the highest surface when stale. */
    fun track(hot: Boolean = false) = when {
        !live -> Tint(Role.SURFACE_CONTAINER_HIGHEST)
        hot -> Tint(Role.ERROR_CONTAINER)
        else -> Tint(Role.SECONDARY_CONTAINER)
    }

    /** Labels and units. */
    val label = Tint(Role.ON_SURFACE_VARIANT)

    /** Body text. */
    val text = Tint(Role.ON_SURFACE)

    /** The fill of tiles: the lowest container, so gauge tracks (secondary container) stand out on it. */
    val tile = Tint(Role.SURFACE_CONTAINER_LOWEST)

    /** Words. */
    fun word(word: Word, vararg args: Any): String = env.words.get(word, *args)

    // ---------------------------------------------------------------- state

    /** True when this state has nothing honest to show but a poster. */
    val needsPoster: Boolean get() = stats == null || state in LaptopStates.NEEDS_REPAIR

    /** When the laptop was last live, as a wall-clock time ("4:21"), or null if never. */
    fun seenText(): String? = (stats?.seenAtMs?.takeIf { it > 0 } ?: scene.view.snapshot.lastLiveMs)?.let(env.clockText)

    /** " Live." or " Last seen 4:21.", to end a spoken description. */
    fun spokenState(): String {
        val t = if (live) word(Word.CD_LIVE) else seenText()?.let { word(Word.CD_SEEN, it) } ?: word(Word.CD_STALE)
        return " $t"
    }

    // ---------------------------------------------------------------- chrome

    /**
     * The header: the widget's [sym] in its accent, [title], the status pill at the right (its text shortened to
     * fit) and, unless [rule] is false, a divider under them. Returns the y where content starts.
     */
    fun header(title: String?, sym: Sym, rule: Boolean = !small): Float {
        val size = if (small) HEAD_ICON_SMALL else HEAD_ICON
        val top = pad
        val rowH = CHIP_H
        val box = Box.of(pad, top + (rowH - size) / 2f, size, size)
        add("badge", Icon(sym, box, if (live) Tint(accent.main) else label))
        val chipRight = frame.w - pad
        val titleX = pad + size + ICON_GAP
        val type = if (small) Type.LABEL_STRONG else Type.TITLE
        // The chip gives way to a whole title: a shorter status, then (while live) the dot alone.
        val titleW = title?.let { ts.width(it, type) } ?: 0f
        val wholeTitle = innerW - size - ICON_GAP - titleW - GAP
        val room0 = if (title == null) innerW - size - ICON_GAP else maxOf(wholeTitle, MIN_CHIP)
        val cy = top + rowH / 2f
        val chipW = chip(chipRight, cy, room = room0)
            ?: chip(chipRight, cy, room = innerW - size - ICON_GAP - MIN_TITLE)
            ?: 0f
        val room = chipRight - chipW - (if (chipW > 0f) GAP else 0f) - titleX
        if (title != null && room > 0f) {
            add("title", ts.run(title, titleX, cy + ts.cap(type) / 2f, type, text, room))
        }
        if (!rule) return top + rowH + HEADER_GAP_SMALL
        val y = top + rowH + RULE_GAP
        rule("header.rule", y)
        return y + RULE_GAP + RULE
    }

    // ---------------------------------------------------------------- dividers and footer

    /** A horizontal M3 divider (outline variant, 1 dp) at [y], across the content width unless [x0]..[x1] say. */
    fun rule(name: String, y: Float, x0: Float = pad, x1: Float = frame.w - pad) =
        add(name, Rect(Box(x0, y, x1, y + RULE), Tint(Role.OUTLINE_VARIANT)))

    /** A vertical M3 divider at [x] from [y0] to [y1]. */
    fun vrule(name: String, x: Float, y0: Float, y1: Float) =
        add(name, Rect(Box(x - RULE / 2f, y0, x + RULE / 2f, y1), Tint(Role.OUTLINE_VARIANT)))

    /**
     * The footer: a divider and one line of [parts] joined by " · " (as many as fit, in order) with its baseline
     * at [bottom]'s cap line. Returns true when anything was set.
     */
    fun footer(parts: List<String>, bottom: Float): Boolean {
        val type = Type.LABEL
        val sep = " · "
        var line = ""
        for (part in parts) {
            val next = if (line.isEmpty()) part else line + sep + part
            if (ts.width(next, type) > innerW) break
            line = next
        }
        if (line.isEmpty()) return false
        rule("footer.rule", bottom - FOOTER_H)
        add("footer", ts.run(line, pad, bottom - 1f, type, label, innerW + 1f))
        return true
    }

    /**
     * The status chip, its right edge at [right] and centred on [cy]: the longest status text that fits [room].
     * Returns its width, or null when none fits.
     */
    fun chip(right: Float, cy: Float, room: Float): Float? {
        val (bg, fg) = chipRoles()
        val type = Type.LABEL_STRONG
        val dot = if (live) DOT else 0f
        val extra = CHIP_PAD * 2 + if (dot > 0f) dot + DOT_GAP else 0f
        val texts = Stamps.texts(this) + if (live) listOf("") else emptyList()
        val text = texts.firstOrNull { (if (it.isEmpty()) DOT + CHIP_PAD * 2 else ts.width(it, type) + extra) <= room } ?: return null
        if (text.isEmpty()) {
            // The dot alone: a small pill that still says "live".
            val w = DOT + CHIP_PAD * 2
            val box = Box(right - w, cy - CHIP_H / 2f, right, cy + CHIP_H / 2f)
            add("chip", Rect(box, Tint(bg), Float.MAX_VALUE), Shape(Silhouette.CIRCLE, Box.square(box.cx, cy, DOT), Tint(accent.main)))
            return w
        }
        val w = ts.width(text, type) + extra
        val box = Box(right - w, cy - CHIP_H / 2f, right, cy + CHIP_H / 2f)
        val prims = buildList<Prim> {
            add(Rect(box, Tint(bg), Float.MAX_VALUE))
            if (dot > 0f) add(Shape(Silhouette.CIRCLE, Box.square(box.l + CHIP_PAD + dot / 2f, cy, dot), Tint(accent.main)))
            ts.run(text, box.l + CHIP_PAD + if (dot > 0f) dot + DOT_GAP else 0f, cy + ts.cap(type) / 2f, type, Tint(fg), w)?.let(::add)
        }
        add(Element("chip", prims))
        return w
    }

    private fun chipRoles(): Pair<Role, Role> = when (state) {
        LaptopState.LIVE -> accent.container to accent.onContainer
        LaptopState.CONNECTING, LaptopState.UNPAIRED -> Role.SECONDARY_CONTAINER to Role.ON_SECONDARY_CONTAINER
        else -> Role.ERROR_CONTAINER to Role.ON_ERROR_CONTAINER
    }

    /**
     * The poster for a state without data ([needsPoster]): the state's shape with its symbol, the title and the
     * hint, side by side on wide widgets and stacked on narrow ones. Returns the spoken description.
     */
    fun poster(title: String?, sym: Sym): String {
        val p = Posters.forState(state)
        val withHeader = frame.h >= POSTER_HEADER_MIN_H && frame.w >= POSTER_HEADER_MIN_W
        val top = if (withHeader) header(title, sym) else pad
        val box = Box(pad, top, frame.w - pad, frame.h - pad)
        val (bg, fg) = if (p.trouble) Role.ERROR_CONTAINER to Role.ON_ERROR_CONTAINER else Role.SECONDARY_CONTAINER to Role.ON_SECONDARY_CONTAINER
        val headline = word(p.title)
        val hint = word(p.hint).split('\n')
        val beside = box.w >= box.h * BESIDE_RATIO
        val shapeSize = if (beside) minOf(box.h, box.w * SHAPE_SHARE) else minOf(box.w * SHAPE_SHARE, box.h * STACK_SHAPE_SHARE)
        val shapeBox = if (beside) Box.of(box.l, box.cy - shapeSize / 2f, shapeSize, shapeSize) else Box.of(box.l, box.t, shapeSize, shapeSize)
        add("poster.shape", Shape(p.silhouette, shapeBox, Tint(bg)), Icon(p.sym, Box.square(shapeBox.cx, shapeBox.cy, shapeSize * POSTER_ICON), Tint(fg)))
        val textX = if (beside) shapeBox.r + GAP * 2 else box.l
        val textW = box.r - textX
        val head = Type.HEADLINE.at(if (beside && box.h >= BIG_POSTER_H) TITLE_BIG else Type.TITLE.size)
        val headH = ts.cap(head)
        val lineH = Type.BODY_SMALL.size * LINE
        val shown = hint.take(((box.b - (if (beside) box.t else shapeBox.b + GAP) - headH - GAP) / lineH).toInt().coerceAtLeast(0))
        val blockH = headH + if (shown.isEmpty()) 0f else GAP + lineH * shown.size
        val y0 = if (beside) box.cy - blockH / 2f else shapeBox.b + GAP
        val runs = buildList<Prim> {
            val shortTitle = if (ts.width(headline, head) > textW) word(p.short) else headline
            ts.run(shortTitle, textX, y0 + headH, head, text, textW)?.let(::add)
            shown.forEachIndexed { i, line ->
                ts.run(line, textX, y0 + headH + GAP + lineH * (i + 1) - (lineH - ts.cap(Type.BODY_SMALL)) / 2f, Type.BODY_SMALL, label, textW)?.let(::add)
            }
        }
        add(Element("poster.text", runs))
        return word(p.spoken)
    }

    // ---------------------------------------------------------------- parts

    /** A tile behind a group (kept for the posters and buttons; content sits on the card itself), nested radius. */
    fun tile(name: String, box: Box) = add(name, Rect(box, tile, tileRadius))

    /**
     * A numeral: [figure] at [size] with its [unit] set small beside it, starting at [x] on [baseline]. Returns its
     * runs (figure first) and its total width.
     */
    fun numeral(figure: String, unit: String, x: Float, baseline: Float, size: Float, tint: Tint, maxWidth: Float): Pair<List<Glyphs>, Float> {
        val type = Type.FIGURE.at(size)
        val f = ts.run(figure, x, baseline, type, tint, maxWidth, figures = true) ?: return emptyList<Glyphs>() to 0f
        if (unit.isEmpty()) return listOf(f) to f.width
        // The unit is set small beside the figure, but never below the smallest legible size.
        val unitType = Type((size * UNIT_SHARE).coerceAtLeast(minOf(MIN_UNIT, size)), UNIT_WEIGHT)
        val u = ts.run(
            unit, f.x + f.width + size * UNIT_GAP, baseline, unitType, if (tint.role == Role.ON_SURFACE) label else tint,
            maxWidth - f.width - size * UNIT_GAP + FIT_SLACK, figures = true,
        )
        return listOfNotNull(f, u) to (u?.let { it.x + it.width - x } ?: f.width)
    }

    /** The size at which [figure] plus a small [unit] fills [width], at most [max]. */
    fun numeralSize(figure: String, unit: String, width: Float, max: Float): Float {
        val atOne = ts.width(figure, Type.FIGURE.at(1f)) + if (unit.isEmpty()) 0f else ts.width(unit, Type(UNIT_SHARE, UNIT_WEIGHT)) + UNIT_GAP
        var size = (width / atOne.coerceAtLeast(EPS)).coerceIn(MIN_FIGURE, max.coerceAtLeast(MIN_FIGURE))
        // Small figures keep their unit at the legible minimum, which takes more of the width: shrink to make room.
        while (size > MIN_FIGURE && unit.isNotEmpty() && numeralWidth(figure, unit, size) > width) size -= 1f
        return size
    }

    /** The width of [figure] with its [unit] at [size]. */
    fun numeralWidth(figure: String, unit: String, size: Float): Float {
        val f = ts.width(figure, Type.FIGURE.at(size))
        if (unit.isEmpty()) return f
        return f + size * UNIT_GAP + ts.width(unit, Type((size * UNIT_SHARE).coerceAtLeast(minOf(MIN_UNIT, size)), UNIT_WEIGHT))
    }

    /** A gauge in the widget's style: a ring centred in [box] (RING, WAVE) or a bar along [box]'s bottom (BAR). */
    fun gauge(fraction: Double?, box: Box, hot: Boolean, style: GaugeStyle = scene.options.gauge, ringStroke: Float = RING_STROKE): Prim {
        val f = (fraction ?: 0.0).toFloat().coerceIn(0f, 1f)
        return when (style) {
            GaugeStyle.BAR -> Bar(Box(box.l, box.b - BAR_H, box.r, box.b), f, data(hot), track(hot))
            GaugeStyle.RING, GaugeStyle.WAVE -> {
                val r = minOf(box.w, box.h) / 2f - ringStroke / 2f - (if (style == GaugeStyle.WAVE) WAVE_ROOM else 0f)
                Ring(box.cx, box.cy, r.coerceAtLeast(ringStroke), ringStroke, f, data(hot), track(hot), wavy = style == GaugeStyle.WAVE)
            }
        }
    }

    /**
     * A linear gauge across [box] (its height is the bar's). The wave is the busy signal (DESIGN "Wavy means
     * working"): a live gauge past [BUSY] waves, as the WAVE style always does; each print moves the wave along.
     */
    fun bar(fraction: Double?, box: Box, hot: Boolean, wavy: Boolean = busy(fraction), phase: Float = wavePhase()) =
        Bar(box, (fraction ?: 0.0).toFloat().coerceIn(0f, 1f), data(hot), track(hot), wavy, phase)

    /** True when a gauge at [fraction] should wave: the WAVE style, or live and past [BUSY]. */
    fun busy(fraction: Double?): Boolean = scene.options.gauge == GaugeStyle.WAVE || (live && (fraction ?: 0.0) >= BUSY)

    /** Where the wave stands on this print (0..1), so a sequence of prints moves it along. */
    fun wavePhase(): Float = (env.nowMs % WAVE_PERIOD_MS).toFloat() / WAVE_PERIOD_MS

    /**
     * A sparkline of [history] (oldest first, the last [windowS] seconds) scaled by [scale] (100 for percentages),
     * filled under the curve. Null with fewer than two points.
     */
    fun spark(history: List<Double>, box: Box, windowS: Int, scale: Double, tint: Tint, fill: Boolean = true): Spark? {
        val tail = history.takeLast(windowS).filter { it.isFinite() }
        if (tail.size < 2 || box.w < 2f || box.h < 2f) return null
        val values = FloatArray(tail.size) { (tail[it] / scale.coerceAtLeast(EPS.toDouble())).toFloat().coerceIn(0f, 1f) }
        return Spark(box, values, tint, if (fill) tint.fade(FILL_ALPHA) else null, SPARK_STROKE, dot = live)
    }

    /**
     * A row of fact pills along [y] (their top): each a symbol and a short text, as many as fit [w] from [x].
     * Returns the pills' height, or 0 when none fit.
     */
    fun facts(name: String, facts: List<Pair<Sym, String>>, x: Float, y: Float, w: Float): Float {
        var cx = x
        var shown = 0
        facts.forEachIndexed { i, (sym, t) ->
            val tw = ts.width(t, Type.LABEL)
            val pw = FACT_PAD + FACT_ICON + FACT_ICON_GAP + tw + FACT_PAD
            if (cx + pw > x + w + Box.EPSILON) return@forEachIndexed
            val box = Box.of(cx, y, pw, FACT_H)
            add(
                "$name$i",
                Rect(box, tile, Float.MAX_VALUE),
                Icon(sym, Box.of(cx + FACT_PAD, box.cy - FACT_ICON / 2f, FACT_ICON, FACT_ICON), label),
                ts.run(t, cx + FACT_PAD + FACT_ICON + FACT_ICON_GAP, box.cy + ts.cap(Type.LABEL) / 2f, Type.LABEL, text, tw + 1f),
            )
            cx += pw + FACT_GAP
            shown++
        }
        return if (shown > 0) FACT_H else 0f
    }

    companion object {
        /** Gap between parts. */
        const val GAP = 8f

        /** Height of a fact pill. */
        const val FACT_H = 24f

        /** A divider's thickness (M3 divider: 1 dp). */
        const val RULE = 1f

        /** Space on each side of a divider. */
        const val RULE_GAP = 10f

        /** The footer's height: divider, space and one line of labels. */
        const val FOOTER_H = 22f

        /** Gap between two columns (a divider in the middle). */
        const val COL_GAP = 24f

        /** A gauge past this share waves while live. */
        const val BUSY = 0.5

        /** Thickness of a linear gauge (M3 linear progress: 4 dp track; decision: 8 dp so widgets read at a glance). */
        const val BAR_H = 8f

        /** Ring stroke (decision: 8 dp on widgets). */
        const val RING_STROKE = 8f

        /** Extra room a wavy ring needs for its amplitude. */
        const val WAVE_ROOM = 2f

        private const val PAD = 16f
        private const val PAD_SMALL = 14f
        private const val PAD_WIDE = 20f
        private const val WIDE_W = 300f
        private const val WIDE_H = 170f
        private const val HEAD_ICON = 18f
        private const val HEAD_ICON_SMALL = 16f
        private const val ICON_GAP = 8f
        private const val HEADER_GAP_SMALL = 10f
        private const val WAVE_PERIOD_MS = 4_000L
        private const val SMALL_W = 160f
        private const val SMALL_H = 120f
        private const val MIN_RADIUS = 8f
        private const val MAX_RADIUS = 40f
        private const val MIN_TILE_RADIUS = 8f
        private const val MIN_TITLE = 40f
        private const val MIN_CHIP = 26f
        private const val CHIP_H = 22f
        private const val CHIP_PAD = 10f
        private const val DOT = 6f
        private const val DOT_GAP = 6f
        private const val POSTER_HEADER_MIN_H = 130f
        private const val POSTER_HEADER_MIN_W = 150f
        private const val BESIDE_RATIO = 1.35f
        private const val SHAPE_SHARE = 0.42f
        private const val STACK_SHAPE_SHARE = 0.45f
        private const val POSTER_ICON = 0.42f
        private const val BIG_POSTER_H = 90f
        private const val TITLE_BIG = 20f
        private const val LINE = 1.33f
        private const val UNIT_SHARE = 0.42f
        private const val MIN_UNIT = 10f
        private const val FIT_SLACK = 0.5f
        private const val UNIT_WEIGHT = 500
        private const val UNIT_GAP = 0.06f
        private const val MIN_FIGURE = 14f
        private const val EPS = 0.001f
        private const val SPARK_STROKE = 2.5f
        private const val FILL_ALPHA = 0.22f
        private const val FACT_PAD = 8f
        private const val FACT_ICON = 14f
        private const val FACT_ICON_GAP = 4f
        private const val FACT_GAP = 6f
    }
}

/** The status chip's words for each state, longest first so the header can pick what fits. */
object Stamps {
    /** Candidate status texts for [card]'s state, longest first. */
    fun texts(card: Card): List<String> {
        val seen = card.seenText()?.takeIf { card.stats != null }
        val latency = card.stats?.latencyMs ?: 0L
        val words: List<Pair<Word, Array<Any>>> = when (card.state) {
            LaptopState.LIVE -> if (card.scene.view.snapshot.liveRemote) {
                listOf(Word.STAMP_REMOTE_MS to arrayOf<Any>(latency), Word.STAMP_LIVE_REMOTE to emptyArray(), Word.STAMP_LIVE to emptyArray())
            } else {
                listOf(Word.STAMP_LIVE_MS to arrayOf<Any>(latency), Word.STAMP_LIVE to emptyArray())
            }
            LaptopState.OFFLINE -> if (seen != null) {
                listOf(Word.STAMP_ASLEEP_SEEN to arrayOf<Any>(seen), Word.STAMP_SEEN to arrayOf<Any>(seen))
            } else {
                listOf(Word.STAMP_ASLEEP to emptyArray())
            }
            LaptopState.NO_WIFI -> if (seen != null) {
                listOf(Word.STAMP_NO_WIFI_SEEN to arrayOf<Any>(seen), Word.STAMP_NO_WIFI to emptyArray())
            } else {
                listOf(Word.STAMP_NO_WIFI to emptyArray())
            }
            LaptopState.CONNECTING -> listOf(Word.STAMP_CONNECTING to emptyArray(), Word.STAMP_WAIT to emptyArray())
            LaptopState.UNPAIRED -> listOf(Word.STAMP_PAIR to emptyArray(), Word.STAMP_PAIR_SHORT to emptyArray())
            LaptopState.UNAUTHORIZED -> listOf(Word.STAMP_REPAIR to emptyArray(), Word.STAMP_REPAIR_SHORT to emptyArray())
            LaptopState.LOCKED -> listOf(Word.STAMP_LOCKED to emptyArray())
            LaptopState.CERT_CHANGED -> listOf(Word.STAMP_CERT to emptyArray(), Word.STAMP_CERT_SHORT to emptyArray())
        }
        return words.map { (w, args) -> card.word(w, *args) }
    }

    /** A short status for widgets too small for a chip: "Live", "Seen 4:21", "Asleep". */
    fun short(card: Card): String = texts(card).last()
}

/** What a poster says and shows for a state without data. [short] is the title when the full one does not fit. */
data class Poster(
    val title: Word,
    val hint: Word,
    val spoken: Word,
    val trouble: Boolean,
    val silhouette: Silhouette,
    val sym: Sym,
    val short: Word = title,
)

/** The poster for each state (DESIGN "Verdict to shape" for the shapes). */
object Posters {
    /** The poster shown for [state] when there is nothing honest to show. */
    fun forState(state: LaptopState): Poster = when (state) {
        LaptopState.UNPAIRED -> Poster(Word.POSTER_PAIR, Word.HINT_PAIR, Word.CD_UNPAIRED, false, Silhouette.COOKIE_12, Sym.LINK)
        LaptopState.LIVE, LaptopState.CONNECTING ->
            Poster(Word.POSTER_CONNECTING, Word.HINT_CONNECTING, Word.CD_CONNECTING, false, Silhouette.COOKIE_12, Sym.HOURGLASS, short = Word.STAMP_WAIT)
        LaptopState.OFFLINE -> Poster(Word.POSTER_ASLEEP, Word.HINT_ASLEEP, Word.CD_ASLEEP, false, Silhouette.CIRCLE, Sym.BEDTIME)
        LaptopState.NO_WIFI -> Poster(Word.POSTER_NO_WIFI, Word.HINT_NO_WIFI, Word.CD_NO_WIFI, false, Silhouette.CIRCLE, Sym.WIFI_OFF, short = Word.POSTER_NO_WIFI_SHORT)
        LaptopState.UNAUTHORIZED -> Poster(Word.POSTER_REPAIR, Word.HINT_REPAIR, Word.CD_REPAIR, true, Silhouette.SQUARE, Sym.LINK)
        LaptopState.LOCKED -> Poster(Word.POSTER_LOCKED, Word.HINT_LOCKED, Word.CD_LOCKED, true, Silhouette.SQUARE, Sym.LOCK)
        LaptopState.CERT_CHANGED -> Poster(Word.POSTER_CERT, Word.HINT_CERT, Word.CD_CERT, true, Silhouette.SQUARE, Sym.WARNING, short = Word.STAMP_CERT_SHORT)
    }
}
