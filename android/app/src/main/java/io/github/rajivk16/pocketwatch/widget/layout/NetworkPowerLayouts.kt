package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.core.Format
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.widget.kit.Box
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.Icon
import io.github.rajivk16.pocketwatch.widget.kit.Prim
import io.github.rajivk16.pocketwatch.widget.kit.Shape
import io.github.rajivk16.pocketwatch.widget.kit.Sym
import io.github.rajivk16.pocketwatch.widget.kit.Tint
import io.github.rajivk16.pocketwatch.widget.kit.Type
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle
import kotlin.math.log10
import kotlin.math.pow

/**
 * Network (2x2): download and upload figures with automatic units, each led by an arrow in a small shape, and a
 * dual sparkline (download filled in the accent, upload as a line in the second role) scaled to a 1-2-5 peak.
 *
 * Breakpoints:
 * - width >= 250: download and upload side by side, the sparkline across the full width below.
 * - otherwise stacked: download, upload, sparkline.
 * - the sparkline gives way first when short, then the scale line ("Peak 2 MB/s · 60 s").
 */
object NetworkLayout : WidgetLayout {
    private const val WIDE_W = 250f
    private const val ROW_MIN = 26f
    private const val ROW_MAX = 44f
    private const val SPARK_MIN = 24f
    private const val SPARK_MAX = 90f
    private const val SPARK_PRIORITY = 20
    private const val SCALE_PRIORITY = 10
    private const val BADGE = 24f
    private const val MAX_FIGURE = 34f

    override fun compose(scene: Scene, frame: Frame, env: Env): DisplayList {
        val c = Card(scene, frame, env)
        val s = c.stats
        val title = c.word(Word.LBL_NETWORK)
        if (c.needsPoster || s == null) return c.build(c.poster(title, Sym.WIFI))
        val top = c.header(title, Sym.WIFI)
        val wide = frame.w >= WIDE_W
        val h = c.scene.view.history
        val window = scene.options.window.seconds
        val downH = h.netDownKbps.takeLast(window)
        val upH = h.netUpKbps.takeLast(window)
        val peak = nicePeak(((downH + upH).maxOrNull() ?: 0.0).coerceAtLeast(MIN_PEAK_KBPS))
        val bands = buildList {
            if (wide) add(Band("figures", ROW_MIN, ROW_MAX, slack = 0f)) else {
                add(Band("down", ROW_MIN, ROW_MAX, slack = 0f))
                add(Band("up", ROW_MIN, ROW_MAX, gap = Card.GAP / 2f, slack = 0f))
            }
            add(Band("spark", SPARK_MIN, SPARK_MAX, SPARK_PRIORITY, Card.GAP))
            add(Band("scale", c.ts.cap(Type.LABEL) + 4f, priority = SCALE_PRIORITY, gap = Card.GAP / 2f, slack = 0f))
        }
        val spans = Flow.stack(top, frame.h - c.pad, bands, tailSlack = 0f)
        if (wide) {
            spans["figures"]?.let { sp ->
                val half = (c.innerW - Card.GAP) / 2f
                figure(c, "down", Sym.DOWN, s.netDownKbps, Box(c.pad, sp.top, c.pad + half, sp.bottom), second = false)
                figure(c, "up", Sym.UP, s.netUpKbps, Box(c.pad + half + Card.GAP, sp.top, frame.w - c.pad, sp.bottom), second = true)
            }
        } else {
            spans["down"]?.let { figure(c, "down", Sym.DOWN, s.netDownKbps, Box(c.pad, it.top, frame.w - c.pad, it.bottom), second = false) }
            spans["up"]?.let { figure(c, "up", Sym.UP, s.netUpKbps, Box(c.pad, it.top, frame.w - c.pad, it.bottom), second = true) }
        }
        spans["spark"]?.let { sp ->
            val box = Box(c.pad, sp.top, frame.w - c.pad, sp.bottom)
            c.tile("spark.tile", box)
            val inner = box.inset(6f)
            c.add("spark", c.spark(downH, inner, window, peak, c.data()), c.spark(upH, inner, window, peak, c.second(), fill = false))
        }
        spans["scale"]?.let { sp ->
            c.add("scale", c.ts.run(c.word(Word.NET_SCALE, Format.rateFromKbps(peak), window), c.pad, sp.bottom - 2f, Type.LABEL, c.label, c.innerW))
        }
        val down = Readings.rateText(s.netDownKbps ?: 0.0)
        val up = Readings.rateText(s.netUpKbps ?: 0.0)
        return c.build(c.word(Word.CD_NETWORK, down, up) + c.spokenState())
    }

    private fun figure(c: Card, name: String, sym: Sym, kbps: Double?, box: Box, second: Boolean) {
        val badge = Box.of(box.l, box.cy - BADGE / 2f, BADGE, BADGE)
        val (bg, fg) = when {
            !c.live -> Role.SURFACE_CONTAINER_HIGHEST to Role.ON_SURFACE_VARIANT
            second -> Role.TERTIARY_CONTAINER to Role.ON_TERTIARY_CONTAINER
            else -> c.accent.container to c.accent.onContainer
        }
        val (figure, unit) = Readings.rate(kbps)
        val x = badge.r + Card.GAP
        val size = minOf(c.numeralSize(figure, unit, box.r - x, MAX_FIGURE), box.h / Type.CAP * 0.9f)
        val (runs, _) = c.numeral(figure, unit, x, box.cy + size * Type.CAP / 2f, size, c.figure(), box.r - x)
        c.add(name, Shape(Silhouette.CIRCLE, badge, Tint(bg)), Icon(sym, badge.inset(4f), Tint(fg)), *runs.toTypedArray())
    }

    /** The smallest 1-2-5 step (1, 2, 5, 10, 20, 50 ... kbps) at or above [kbps]. */
    fun nicePeak(kbps: Double): Double {
        val exp = 10.0.pow(kotlin.math.floor(log10(kbps)))
        return listOf(1.0, 2.0, 5.0, 10.0).map { it * exp }.first { it >= kbps - 1e-9 }
    }

    private const val MIN_PEAK_KBPS = 100.0
}

/**
 * Power (2x2): the battery as a ring (wavy while charging) with its percentage inside, whether it is plugged in,
 * the time left, the 4.1 extras (watts, health) and the uptime.
 *
 * Breakpoints: the ring sits at the left with the lines beside it when they fit beside a ring of at least 64 dp;
 * otherwise the lines go under the ring. On a short widget (4x1) a small ring with the lines after it, as many as
 * fit. Without a battery (a desktop, or an agent that does not say) it shows "No battery" and the uptime.
 */
object PowerLayout : WidgetLayout {
    private const val MIN_RING = 64f
    private const val MAX_RING = 108f
    private const val GRID_FROM_W = 180f
    private const val HEAD_H = 22f
    private const val GRID_ROW_H = 24f
    private const val LINES_MIN_W = 76f
    private const val BESIDE_MIN_RING = 56f
    private const val ICONS_FROM_W = 104f
    private const val LINE_H = 18f
    private const val RING_STROKE = 10f

    override fun compose(scene: Scene, frame: Frame, env: Env): DisplayList {
        val c = Card(scene, frame, env)
        val s = c.stats
        val title = c.word(Word.LBL_POWER)
        if (c.needsPoster || s == null) return c.build(c.poster(title, Sym.BATTERY))
        val short = frame.h < 130f
        val top = if (short) c.pad else c.header(title, if (s.plugged == true) Sym.CHARGING else Sym.BATTERY)
        val bottom = frame.h - c.pad
        val lines = lines(c, s)
        val pct = s.battery
        val room = bottom - top
        // Beside when the lines keep their width next to the ring (the ring gives up width first).
        val besideRing = minOf(room, MAX_RING, c.innerW - LINES_MIN_W - Card.GAP * 2)
        val beside = besideRing >= BESIDE_MIN_RING
        val ring = if (beside) besideRing else minOf(c.innerW, room - LINE_H * 2).coerceIn(MIN_RING.coerceAtMost(room), MAX_RING)
        val ringBox = if (beside) Box.of(c.pad, top + (room - ring) / 2f, ring, ring) else Box.of(c.pad + (c.innerW - ring) / 2f, top, ring, ring)
        val low = Power.low(s)
        if (pct != null) {
            val charging = s.plugged == true && pct < FULL
            val style = if (charging) GaugeStyle.WAVE else scene.options.gauge.takeIf { it != GaugeStyle.BAR } ?: GaugeStyle.RING
            val gauge = c.gauge(pct / PERCENT, ringBox, low, style, if (ring < MIN_RING + 8f) Card.RING_STROKE else RING_STROKE)
            val text = pct.toString()
            val size = minOf(c.numeralSize(text, "%", ring * 0.5f, ring * 0.32f), ring * 0.32f)
            val (runs, w) = c.numeral(text, "%", 0f, 0f, size, c.figure(low), ring)
            val centred = runs.map { it.copy(x = it.x + ringBox.cx - w / 2f, baseline = ringBox.cy + size * Type.CAP / 2f) }
            c.add("ring", gauge, *centred.toTypedArray())
        } else {
            val box = ringBox.inset(ring * 0.08f)
            c.add("ring", Shape(Silhouette.CIRCLE, box, Tint(Role.SURFACE_CONTAINER_HIGHEST)), Icon(Sym.POWER, box.inset(box.w * 0.28f), c.label))
        }
        val lx = if (beside) ringBox.r + Card.GAP * 2 else c.pad
        val lw = frame.w - c.pad - lx
        if (beside && lw >= GRID_FROM_W && lines.size > 2) {
            grid(c, lines, lx, lw, top, room, low)
        } else {
            val ly = if (beside) top + (room - LINE_H * lines.size.coerceAtMost((room / LINE_H).toInt())) / 2f else ringBox.b + Card.GAP
            val fit = ((bottom - ly) / LINE_H).toInt().coerceAtLeast(0)
            // Narrow columns give the symbols' room to the words.
            val icons = lw >= ICONS_FROM_W
            val tx = lx + if (icons) ICON_ROOM else 0f
            lines.take(fit).forEachIndexed { i, (sym, line, strong) ->
                val base = ly + LINE_H * i + LINE_H / 2f + c.ts.cap(Type.LABEL) / 2f
                val type = if (strong) Type.LABEL_STRONG else Type.BODY_SMALL
                val tint = if (strong && low && c.live) Tint(Role.ERROR) else if (strong) c.text else c.label
                c.add(
                    "line$i",
                    if (icons) Icon(sym, Box.of(lx, base - c.ts.cap(type) / 2f - 7f, 14f, 14f), c.label) as Prim else null,
                    c.ts.run(line, tx, base, type, tint, frame.w - c.pad - tx),
                )
            }
        }
        val spokenPct = pct?.toString() ?: c.word(Word.POWER_NO_BATTERY)
        return c.build(c.word(Word.CD_POWER, spokenPct, lines.firstOrNull()?.second ?: "") + c.spokenState())
    }

    /**
     * Wide cards: the state as a headline ("On battery"), then the other lines as a two-column grid of
     * symbol and value, the block centred beside the ring.
     */
    private fun grid(c: Card, lines: List<Triple<Sym, String, Boolean>>, x: Float, w: Float, top: Float, room: Float, low: Boolean) {
        val head = lines.first()
        val rest = lines.drop(1)
        val rows = (rest.size + 1) / 2
        val blockH = HEAD_H + Card.GAP + rows * GRID_ROW_H
        val y = top + ((room - blockH) / 2f).coerceAtLeast(0f)
        val headTint = if (low && c.live) Tint(Role.ERROR) else c.text
        c.add("line0", c.ts.run(head.second, x, y + c.ts.cap(Type.HEADLINE), Type.HEADLINE, headTint, w))
        val colW = (w - Card.GAP) / 2f
        rest.forEachIndexed { i, (sym, line, _) ->
            val cx = x + (i % 2) * (colW + Card.GAP)
            val base = y + HEAD_H + Card.GAP + (i / 2) * GRID_ROW_H + GRID_ROW_H / 2f + c.ts.cap(Type.LABEL_LARGE) / 2f
            c.add(
                "line${i + 1}",
                Icon(sym, Box.of(cx, base - c.ts.cap(Type.LABEL_LARGE) / 2f - 8f, 16f, 16f), c.label) as Prim,
                c.ts.run(line, cx + ICON_ROOM + 2f, base, Type.LABEL_LARGE, c.text, colW - ICON_ROOM - 2f),
            )
        }
    }

    private fun lines(c: Card, s: Stats): List<Triple<Sym, String, Boolean>> = buildList {
        if (s.battery == null) {
            add(Triple(Sym.POWER, c.word(Word.POWER_NO_BATTERY), true))
            add(Triple(Sym.BOLT, c.word(Word.POWER_MAINS), false))
        } else {
            add(Triple(if (s.plugged == true) Sym.CHARGING else Sym.BATTERY, c.word(if (s.plugged == true) Word.POWER_PLUGGED else Word.POWER_UNPLUGGED), true))
            Power.charge(c, s)?.let { add(Triple(Sym.SCHEDULE, it, false)) }
            Power.extras(c, s).forEach { add(Triple(Sym.BOLT, it, false)) }
        }
        add(Triple(Sym.SPEED, c.word(Word.POWER_UPTIME, Readings.duration(s.uptimeS)), false))
    }

    private const val FULL = 100
    private const val PERCENT = 100.0
    private const val ICON_ROOM = 18f
}
