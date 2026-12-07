package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.widget.kit.Align
import io.github.rajivk16.pocketwatch.widget.kit.Box
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.Prim
import io.github.rajivk16.pocketwatch.widget.kit.Ring
import io.github.rajivk16.pocketwatch.widget.kit.Shape
import io.github.rajivk16.pocketwatch.widget.kit.Sym
import io.github.rajivk16.pocketwatch.widget.kit.Tint
import io.github.rajivk16.pocketwatch.widget.kit.Type
import io.github.rajivk16.pocketwatch.widget.options.Density

/** Session rows, shared by the Claude and Claude sessions widgets. */
object Sessions {
    /** Smallest compact row: name and age on one line. */
    const val COMPACT_MIN = 20f

    /** Largest compact row. */
    const val COMPACT_MAX = 26f

    /** Smallest full row: name, status and activity bar, straight on the card. */
    const val FULL_MIN = 28f

    /** Largest full row. */
    const val FULL_MAX = 40f

    /** Below this width rows are compact (no activity bar). */
    const val FULL_FROM_W = 250f

    private const val IDLE_SPAN_S = 1800.0
    private const val STATUS_SHARE = 0.45f
    private const val BAR_SHARE = 0.26f
    /** Between rows: space, a divider, space. */
    private const val ROW_GAP = 9f
    private const val DOT = 8f
    private const val SLIM_BAR = 4f
    private const val COMPACT_GAP = 4f

    /** A compact row's gap. */
    const val COMPACT_STEP = COMPACT_GAP

    /** Sessions in order: working first, then the most recently active. */
    fun ordered(s: Stats) = s.claude.sortedWith(compareBy({ !it.working }, { it.idleS }))

    /** How full the activity bar is: full while working, fading over half an hour of idling. */
    fun activity(working: Boolean, idleS: Long): Double = if (working) 1.0 else (1 - idleS / IDLE_SPAN_S).coerceIn(0.0, 1.0)

    /**
     * Shows as many session rows as fit between [top] and [bottom] in [w] from [x]. When some do not fit, the last
     * row says how many more there are. [compact] rows are one line without an activity bar.
     */
    fun rows(c: Card, s: Stats, x: Float, w: Float, top: Float, bottom: Float, compact: Boolean) {
        val list = ordered(s)
        val min = if (compact) COMPACT_MIN else FULL_MIN
        val max = if (compact) COMPACT_MAX else FULL_MAX
        // Full rows are list items with a divider between them; compact rows sit close without one.
        val gap = if (compact) COMPACT_GAP else ROW_GAP
        val slots = minOf(list.size, ((bottom - top + gap) / (min + gap)).toInt())
        if (slots <= 0) return
        val shown = if (slots < list.size) slots - 1 else slots
        val rowH = ((bottom - top + gap) / slots - gap).coerceIn(min, max)
        for (i in 0 until shown) {
            val box = Box(x, top + i * (rowH + gap), x + w, top + i * (rowH + gap) + rowH)
            row(c, list[i], box, "row$i", compact)
            if (!compact && (i < shown - 1 || shown < list.size)) c.rule("row$i.rule", box.b + (gap - Card.RULE) / 2f, x, x + w)
        }
        if (shown < list.size) {
            val y = top + shown * (rowH + gap) + rowH / 2f + c.ts.cap(Type.LABEL) / 2f
            c.add("more", c.ts.run(c.word(Word.SESSION_MORE, list.size - shown), x, y, Type.LABEL, c.label, w))
        }
    }

    private fun row(c: Card, s: Stats.ClaudeSession, box: Box, name: String, compact: Boolean) {
        val statusTint = if (s.working && c.live) Tint(c.accent.main) else c.label
        val nameTint = if (c.live) c.text else c.label
        val cy = box.cy
        if (compact) {
            val status = if (s.working) c.word(Word.SESSION_WORKING) else Readings.idle(s.idleS)
            val st = c.ts.run(status, box.r, cy + c.ts.cap(Type.LABEL) / 2f, Type.LABEL, statusTint, box.w * STATUS_SHARE, Align.END)
            val dotBox = Box.square(box.l + DOT / 2f, cy, DOT)
            val dot = if (s.working && c.live) Shape(Silhouette.CIRCLE, dotBox, Tint(c.accent.main)) else Shape(Silhouette.CIRCLE, dotBox, Tint(Role.OUTLINE_VARIANT))
            val nameW = box.w - DOT - 6f - (st?.width ?: 0f) - Card.GAP
            c.add(name, dot, c.ts.run(s.project, box.l + DOT + 6f, cy + c.ts.cap(Type.LABEL_STRONG) / 2f, Type.LABEL_STRONG, nameTint, nameW), st)
            return
        }
        // A list item straight on the card: name, status, and a slim activity bar that waves while working.
        val status = if (s.working) c.word(Word.SESSION_WORKING) else c.word(Word.SESSION_IDLE, Readings.idle(s.idleS))
        val barW = box.w * BAR_SHARE
        val barH = if (s.working && c.live) Card.BAR_H else SLIM_BAR
        val barBox = Box(box.r - barW, cy - barH / 2f, box.r, cy + barH / 2f)
        val statusRight = barBox.l - Card.GAP * 2
        val st = c.ts.run(status, statusRight, cy + c.ts.cap(Type.LABEL) / 2f, Type.LABEL, statusTint, box.w * STATUS_SHARE, Align.END)
        val nameW = statusRight - (st?.width ?: 0f) - Card.GAP - box.l
        val bar = c.bar(activity(s.working, s.idleS), barBox, hot = false, wavy = s.working && c.live)
        c.add(name, c.ts.run(s.project, box.l, cy + c.ts.cap(Type.TITLE) / 2f, Type.TITLE, nameTint, nameW), st, bar)
    }
}

/**
 * Claude (2x2): the number of working Claude Code sessions inside the pulse's cookie (a circle when none works),
 * what that means ("Working", "Idle") and how many are open, then the sessions themselves.
 *
 * Breakpoints:
 * - width >= 300 with session names: the count and words at the left, the session list beside them.
 * - height for it (about 100 under the header) with names: the list under the count.
 * - otherwise one dot per open session (filled while working), when the dots fit.
 */
object ClaudeLayout : WidgetLayout {
    private const val SHAPE_MAX = 96f
    private const val SHAPE_MIN = 40f
    private const val SHAPE_ABOVE_LIST = 52f
    private const val DOT = 10f
    private const val DOT_GAP = 6f
    private const val MAX_DOTS = 12
    private const val WIDE_LIST_W = 300f
    private const val LIST_BELOW_H = 100f
    private const val COL_SHARE = 0.42f
    private const val COL_MAX = 160f
    private const val WORD_MIN = 13f
    private const val WORD_MAX = 20f

    override fun compose(scene: Scene, frame: Frame, env: Env): DisplayList {
        val c = Card(scene, frame, env)
        val s = c.stats
        val title = c.word(Word.LBL_CLAUDE_SHORT)
        if (c.needsPoster || s == null) return c.build(c.poster(title, Sym.CLAUDE))
        val top = c.header(title, Sym.CLAUDE)
        val bottom = frame.h - c.pad
        val working = s.claudeActive
        val names = s.claude.isNotEmpty()
        val wideList = names && frame.w >= WIDE_LIST_W
        val colW = if (wideList) minOf(c.innerW * COL_SHARE, COL_MAX) else c.innerW
        val listBelow = names && !wideList && bottom - top >= LIST_BELOW_H
        // The shape leaves the words at least their width beside it.
        val wordsW = c.ts.width(c.word(Word.CLAUDE_WORKING), Type.HEADLINE.at(WORD_MIN)) + Card.GAP * 2
        val cap = if (listBelow) SHAPE_ABOVE_LIST else bottom - top - (if (wideList) 0f else DOT + Card.GAP)
        val shapeSize = cap.coerceAtMost(colW - wordsW).coerceIn(SHAPE_MIN, SHAPE_MAX).coerceAtMost(bottom - top)
        val box = Box.of(c.pad, top, shapeSize, shapeSize)
        val (bg, fg) = if (working > 0 && c.live) c.accent.container to c.accent.onContainer else Role.SURFACE_CONTAINER_HIGHEST to Role.ON_SURFACE_VARIANT
        val shape = if (working > 0) Silhouette.COOKIE_12 else Silhouette.CIRCLE
        val count = working.toString()
        val size = minOf(c.numeralSize(count, "", shapeSize * 0.55f, shapeSize * 0.6f), shapeSize * 0.6f)
        val (runs, w) = c.numeral(count, "", 0f, 0f, size, Tint(fg), shapeSize)
        val centred = runs.map { it.copy(x = box.cx - w / 2f, baseline = box.cy + size * Type.CAP / 2f) }
        c.add("count", Shape(shape, box, Tint(bg)), *centred.toTypedArray())
        // Words beside the shape.
        val tx = box.r + Card.GAP + 4f
        val tw = c.pad + colW - tx
        val state = c.word(if (working > 0) Word.CLAUDE_WORKING else if (s.claudeTotal == 0) Word.CLAUDE_NONE else Word.CLAUDE_IDLE)
        val open = c.word(Word.CLAUDE_OPEN, s.claudeTotal)
        val headType = Type.HEADLINE.at(c.ts.sizeToFit(state, Type.HEADLINE, tw, WORD_MAX, WORD_MIN))
        c.add(
            "words",
            c.ts.run(state, tx, box.cy - 2f, headType, if (working > 0 && c.live) Tint(c.accent.main) else c.text, tw),
            c.ts.run(open, tx, box.cy + c.ts.cap(Type.LABEL) + 6f, Type.LABEL, c.label, tw),
        )
        when {
            wideList -> {
                val lx = c.pad + colW + Card.GAP * 2
                val lw = frame.w - c.pad - lx
                Sessions.rows(c, s, lx, lw, top, bottom, compact = lw < Sessions.FULL_FROM_W || scene.options.density == Density.COMPACT)
                dots(c, s, working, box.b + Card.GAP + DOT / 2f, colW, bottom)
            }
            listBelow -> Sessions.rows(c, s, c.pad, c.innerW, box.b + Card.GAP, bottom, compact = frame.w < Sessions.FULL_FROM_W)
            else -> dots(c, s, working, box.b + Card.GAP + DOT / 2f, c.innerW, bottom)
        }
        return c.build(c.word(Word.CD_CLAUDE, working, s.claudeTotal) + c.spokenState())
    }

    /** One dot per open session centred on [y], when the row fits above [bottom]. */
    private fun dots(c: Card, s: Stats, working: Int, y: Float, w: Float, bottom: Float) {
        if (s.claudeTotal == 0 || y + DOT / 2f > bottom) return
        val n = minOf(s.claudeTotal, MAX_DOTS, ((w + DOT_GAP) / (DOT + DOT_GAP)).toInt())
        val dots = (0 until n).map { i ->
            val b = Box.square(c.pad + DOT / 2f + i * (DOT + DOT_GAP), y, DOT)
            if (i < working && c.live) Shape(Silhouette.CIRCLE, b, Tint(c.accent.main)) as Prim
            else Ring(b.cx, b.cy, DOT / 2f - 1f, 2f, 0f, Tint(c.accent.main), Tint(Role.OUTLINE))
        }
        c.add("dots", *dots.toTypedArray())
    }
}

/**
 * Claude sessions (4x2): up to four rows (more when taller): project, working or idle with its age, and an
 * activity bar that is full while working and fades over half an hour of idling.
 *
 * Breakpoints:
 * - width < 250 (or compact density): compact one-line rows (dot, name and age, no bar).
 * - height for every row and more (about 300 and up): + a summary of working sessions on top.
 * - a fact pill "2 working · 5 open" at the bottom when it fits (detailed density).
 * - no sessions: a designed empty state; an agent without names: the counts and a hint to update it.
 */
object SessionsLayout : WidgetLayout {
    private const val WIDE_W = 250f
    private const val SUMMARY_MIN = 36f
    private const val SUMMARY_MAX = 64f
    private const val SUMMARY_PRIORITY = 5
    private const val FOOTER_PRIORITY = 20
    private const val ROW_STEP = 9f
    private const val FULL_ROWS = 3

    override fun compose(scene: Scene, frame: Frame, env: Env): DisplayList {
        val c = Card(scene, frame, env)
        val s = c.stats
        val title = c.word(if (frame.w >= WIDE_W) Word.LBL_SESSIONS else Word.LBL_CLAUDE_SHORT)
        if (c.needsPoster || s == null) return c.build(c.poster(title, Sym.CLAUDE))
        val top = c.header(title, Sym.CLAUDE)
        val description = c.word(Word.CD_SESSIONS, s.claudeActive, s.claudeTotal) + c.spokenState()
        if (s.claude.isEmpty()) {
            empty(c, s, top)
            return c.build(description)
        }
        // Full rows while at least three of them (or all) fit; one-line rows otherwise, so the list stays a list.
        val fullFits = ((frame.h - c.pad - top - Card.RULE_GAP - Card.FOOTER_H) / (Sessions.FULL_MIN + ROW_STEP)).toInt() >= minOf(FULL_ROWS, s.claude.size)
        val compact = frame.w < Sessions.FULL_FROM_W || scene.options.density == Density.COMPACT || !fullFits
        val rowMin = if (compact) Sessions.COMPACT_MIN else Sessions.FULL_MIN
        val rowMax = if (compact) Sessions.COMPACT_MAX else Sessions.FULL_MAX
        val bands = buildList {
            add(Band("summary", SUMMARY_MIN, SUMMARY_MAX, SUMMARY_PRIORITY, slack = 0f))
            add(Band("rows", rowMin, (rowMax + ROW_STEP) * s.claude.size, gap = Card.GAP, slack = 1f))
            // The summary line only when the list is whole: rows come first.
            val roomWithFooter = frame.h - c.pad - top - Card.RULE_GAP - Card.FOOTER_H - Card.GAP
            val allFit = (roomWithFooter + ROW_STEP) / (rowMin + (if (compact) Sessions.COMPACT_STEP else ROW_STEP)) >= s.claude.size
            if (scene.options.density == Density.DETAILED && allFit) add(Band("footer", Card.FOOTER_H, priority = FOOTER_PRIORITY, gap = Card.RULE_GAP, slack = 0f))
        }
        // The summary only joins when every row already fits at its smallest.
        val needed = (rowMin + ROW_STEP) * s.claude.size + SUMMARY_MIN + Card.GAP * 2 + Card.RULE_GAP + Card.FOOTER_H
        val spans = Flow.stack(top, frame.h - c.pad, if (frame.h - c.pad - top >= needed) bands else bands.drop(1))
        spans["summary"]?.let { sp ->
            val count = s.claudeActive.toString()
            val size = sp.height / Type.CAP
            val (runs, w) = c.numeral(count, "", c.pad, sp.bottom, size, if (s.claudeActive > 0) Tint(c.accent.main) else c.figure(), c.innerW / 2f)
            c.add("summary", *runs.toTypedArray(), c.ts.run(c.word(if (s.claudeActive > 0) Word.CLAUDE_WORKING else Word.CLAUDE_IDLE), c.pad + w + Card.GAP, sp.bottom, Type.TITLE, c.text, c.innerW / 2f))
        }
        spans["rows"]?.let { Sessions.rows(c, s, c.pad, c.innerW, it.top, it.bottom, compact) }
        spans["footer"]?.let { c.footer(listOf(c.word(Word.FOOT_SESSIONS, s.claudeActive, s.claudeTotal)), it.bottom) }
        return c.build(description)
    }

    private fun empty(c: Card, s: Stats, top: Float) {
        val (title, hint) = if (s.claudeTotal == 0) {
            c.word(Word.SESSIONS_NONE) to c.word(Word.HINT_SESSIONS_NONE)
        } else {
            c.word(Word.CLAUDE_OPEN, s.claudeTotal) to c.word(Word.HINT_SESSIONS_OLD_AGENT)
        }
        val box = Box(c.pad, top, c.frame.w - c.pad, c.frame.h - c.pad)
        val size = minOf(box.h, SUMMARY_MAX)
        val sb = Box.of(box.l, box.cy - size / 2f, size, size)
        c.add("empty.shape", Shape(Silhouette.CIRCLE, sb, Tint(Role.SURFACE_CONTAINER_HIGHEST)), io.github.rajivk16.pocketwatch.widget.kit.Icon(Sym.CLAUDE, sb.inset(size * 0.28f), c.label))
        val tx = sb.r + Card.GAP * 2
        val lines = hint.split('\n')
        val runs = buildList<Prim> {
            c.ts.run(title, tx, box.cy - 4f, Type.TITLE, c.text, box.r - tx)?.let(::add)
            lines.forEachIndexed { i, l -> c.ts.run(l, tx, box.cy + 12f + i * 16f, Type.BODY_SMALL, c.label, box.r - tx)?.let(::add) }
        }
        c.add(io.github.rajivk16.pocketwatch.widget.kit.Element("empty.text", runs))
    }
}
