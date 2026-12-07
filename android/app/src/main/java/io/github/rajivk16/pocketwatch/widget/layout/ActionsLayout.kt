package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.model.ActionInfo
import io.github.rajivk16.pocketwatch.model.Run
import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.widget.kit.Bar
import io.github.rajivk16.pocketwatch.widget.kit.Box
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.Icon
import io.github.rajivk16.pocketwatch.widget.kit.Prim
import io.github.rajivk16.pocketwatch.widget.kit.Rect
import io.github.rajivk16.pocketwatch.widget.kit.Shape
import io.github.rajivk16.pocketwatch.widget.kit.Sym
import io.github.rajivk16.pocketwatch.widget.kit.Target
import io.github.rajivk16.pocketwatch.widget.kit.Tint
import io.github.rajivk16.pocketwatch.widget.kit.Type
import io.github.rajivk16.pocketwatch.widget.options.Density

/** How an action button looks: ready (tonal, round), armed (error, squarer: the M3 selected morph), busy, idle. */
enum class ButtonLook { READY, ARMED, BUSY, IDLE }

/**
 * Actions (4x2): up to three allowlisted actions as M3 buttons (arm with one tap, run with the second, see
 * `ActionArm`), a status line and, while a run is going, a wavy progress line and its latest output.
 *
 * Breakpoints:
 * - width >= 250 and height < 250 (or compact density): the buttons side by side in one row, as many as stay
 *   96 dp wide.
 * - height >= 250 (detailed): one full-width button per action with its model and duration.
 * - width < 250: one full-width button per row, as many as fit (later ones give way).
 * The buttons are also [Target]s, so the host places tap areas exactly over them.
 */
object ActionsLayout : WidgetLayout {
    private const val MAX_BUTTONS = 3
    private const val LIST_MIN_H = 250f
    private const val NARROW_W = 250f
    private const val MIN_STRIP_BUTTON_W = 96f
    private const val NARROW_ROW_MIN = 40f
    private const val BUTTON_PRIORITY = 50
    private const val STRIP_MIN = 48f
    private const val STRIP_MAX = 96f
    private const val ROW_MIN = 48f
    private const val ROW_MAX = 64f
    private const val OUTPUT_PRIORITY = 10
    private const val ARMED_RADIUS = 12f
    private const val IN = 14f
    private const val ICON = 20f
    private const val PHASE_STEPS = 4

    override fun compose(scene: Scene, frame: Frame, env: Env): DisplayList {
        val c = Card(scene, frame, env)
        val s = c.stats
        val title = s?.host ?: c.word(Word.TITLE_DEFAULT)
        if (c.needsPoster || s == null) return c.build(c.poster(title, Sym.BOLT))
        val top = c.header(title, Sym.BOLT)
        val view = scene.view
        val actions = view.actions.take(MAX_BUTTONS)
        val description = c.word(Word.CD_ACTIONS, actions.size) + c.spokenState()
        if (actions.isEmpty()) {
            empty(c, top)
            return c.build(description)
        }
        val run = view.run
        val running = run?.running == true
        val narrow = frame.w < NARROW_W
        val list = narrow || (frame.h >= LIST_MIN_H && scene.options.density == Density.DETAILED)
        val output = run?.output?.lineSequence()?.lastOrNull { it.isNotBlank() }?.trim()
        val bands = buildList {
            add(Band("status", c.ts.cap(Type.LABEL_STRONG) + 4f, slack = 0f))
            if (running) add(Band("progress", Card.BAR_H + 4f, gap = Card.GAP, slack = 0f))
            if (running && output != null) add(Band("output", c.ts.cap(Type.MONO) + 4f, priority = OUTPUT_PRIORITY, gap = Card.GAP / 2f, slack = 0f))
            if (list) {
                val min = if (narrow) NARROW_ROW_MIN else ROW_MIN
                actions.indices.forEach { add(Band("button$it", min, ROW_MAX, if (it == 0) Band.REQUIRED else BUTTON_PRIORITY - it, Card.GAP)) }
            } else {
                add(Band("strip", STRIP_MIN, STRIP_MAX, gap = Card.GAP + 2f))
            }
        }
        val spans = Flow.stack(top, frame.h - c.pad, bands, tailSlack = 0f)
        status(c, run, actions.firstOrNull { it.id == scene.armedId }, spans.getValue("status"))
        spans["progress"]?.let { sp ->
            // A wavy line that moves along with each live reprint while the run lasts (M3 wavy progress).
            val phase = ((env.nowMs / MS_PER_S) % PHASE_STEPS).toFloat() / PHASE_STEPS
            c.add("progress", Bar(Box(c.pad, sp.top + 2f, frame.w - c.pad, sp.top + 2f + Card.BAR_H), 1f, Tint(c.accent.main), Tint(Role.SECONDARY_CONTAINER), wavy = true, phase = phase))
        }
        spans["output"]?.let { sp -> c.add("output", c.ts.run(output ?: "", c.pad, sp.bottom - 2f, Type.MONO, c.label, c.innerW)) }
        if (list) {
            actions.forEachIndexed { i, a ->
                spans["button$i"]?.let { sp -> button(c, i, a, Box(c.pad, sp.top, frame.w - c.pad, sp.bottom), run, detailed = !narrow) }
            }
        } else {
            spans["strip"]?.let { sp ->
                val n = ((c.innerW + Card.GAP) / (MIN_STRIP_BUTTON_W + Card.GAP)).toInt().coerceIn(1, actions.size)
                val bw = (c.innerW - Card.GAP * (n - 1)) / n
                actions.take(n).forEachIndexed { i, a ->
                    val x = c.pad + i * (bw + Card.GAP)
                    button(c, i, a, Box(x, sp.top, x + bw, sp.bottom), run, detailed = false)
                }
            }
        }
        return c.build(description)
    }

    private fun status(c: Card, run: Run?, armed: ActionInfo?, span: Span) {
        val running = run?.running == true
        val text = when {
            running -> c.word(Word.ACT_RUNNING, run.label)
            !c.live -> c.word(Word.ACT_WAITING)
            armed != null -> c.word(Word.ACT_ARMED, armed.label)
            run != null && run.summary.isNotBlank() -> run.summary
            else -> listOf(c.word(Word.ACT_READY), c.word(Word.ACT_READY_SHORT)).firstOrNull { c.ts.width(it, Type.LABEL_STRONG) <= c.innerW }
                ?: c.word(Word.ACT_READY_SHORT)
        }
        val failed = run != null && !running && run.failed
        val tint = when {
            armed != null && c.live && !running -> Tint(Role.ERROR)
            failed -> Tint(Role.ERROR)
            running -> Tint(c.accent.main)
            else -> c.label
        }
        c.add("status", c.ts.run(text, c.pad, span.bottom - 2f, Type.LABEL_STRONG, tint, c.innerW))
    }

    private fun button(c: Card, i: Int, a: ActionInfo, box: Box, run: Run?, detailed: Boolean) {
        val running = run?.running == true
        val look = when {
            running && run.action == a.id -> ButtonLook.BUSY
            c.scene.armedId == a.id && c.live -> ButtonLook.ARMED
            !c.live || running -> ButtonLook.IDLE
            else -> ButtonLook.READY
        }
        val (bg, fg) = when (look) {
            ButtonLook.READY -> c.accent.container to c.accent.onContainer
            ButtonLook.ARMED -> Role.ERROR to Role.ON_ERROR
            ButtonLook.BUSY -> c.accent.main to onOf(c.accent.main)
            ButtonLook.IDLE -> Role.SURFACE_CONTAINER_HIGHEST to Role.ON_SURFACE_VARIANT
        }
        val model = a.model
        val sub = when (look) {
            ButtonLook.ARMED -> c.word(Word.ACT_AGAIN)
            ButtonLook.BUSY -> c.word(Word.ACT_BUSY)
            else -> when {
                model != null && detailed -> c.word(Word.ACT_MODEL_TIME, model, a.minutes)
                model != null -> model
                detailed -> c.word(Word.ACT_SUB_SCRIPT, a.minutes)
                else -> c.word(Word.ACT_NO_AI)
            }
        }
        // Round when ready; squarer when armed (M3: selected buttons change shape).
        val radius = if (look == ButtonLook.ARMED) ARMED_RADIUS else Float.MAX_VALUE
        val sym = when (look) {
            ButtonLook.ARMED -> Sym.PLAY
            ButtonLook.BUSY -> Sym.HOURGLASS
            else -> if (model != null) Sym.AI else Sym.CLEAN
        }
        val tall = box.h >= ROW_MIN + 4f
        val iconBox = Box.of(box.l + IN, box.cy - ICON / 2f, ICON, ICON)
        val showIcon = box.w >= MIN_STRIP_BUTTON_W + 12f
        val tx = if (showIcon) iconBox.r + 8f else box.l + IN
        val tw = box.r - IN - tx
        val labelType = Type.LABEL_LARGE.copy(weight = 650)
        val prims = buildList<Prim> {
            add(Rect(box, Tint(bg), radius))
            if (showIcon) add(Icon(sym, iconBox, Tint(fg)))
            if (tall) {
                c.ts.run(a.label, tx, box.cy - 1f, labelType, Tint(fg), tw)?.let(::add)
                c.ts.run(sub, tx, box.cy + c.ts.cap(Type.SMALL) + 5f, Type.SMALL, Tint(fg, SUB_ALPHA), tw)?.let(::add)
            } else {
                c.ts.run(a.label, tx, box.cy + c.ts.cap(labelType) / 2f, labelType, Tint(fg), tw)?.let(::add)
            }
            if (look == ButtonLook.ARMED) add(Shape(Silhouette.CIRCLE, Box.square(box.r - IN, box.t + IN * 0.8f, 6f), Tint(Role.ON_ERROR)))
        }
        c.add(io.github.rajivk16.pocketwatch.widget.kit.Element("button$i", prims))
        c.target(Target(i, box, c.word(Word.CD_ACTION, a.label, sub)))
    }

    private fun onOf(role: Role): Role = when (role) {
        Role.PRIMARY -> Role.ON_PRIMARY
        Role.SECONDARY -> Role.ON_SECONDARY
        Role.TERTIARY -> Role.ON_TERTIARY
        else -> Role.ON_SURFACE
    }

    private fun empty(c: Card, top: Float) {
        val box = Box(c.pad, top, c.frame.w - c.pad, c.frame.h - c.pad)
        val size = minOf(box.h, 64f)
        val sb = Box.of(box.l, box.cy - size / 2f, size, size)
        c.add("empty.shape", Shape(Silhouette.CIRCLE, sb, Tint(Role.SURFACE_CONTAINER_HIGHEST)), Icon(Sym.BOLT, sb.inset(size * 0.28f), c.label))
        val tx = sb.r + Card.GAP * 2
        val runs = buildList<Prim> {
            c.ts.run(c.word(Word.ACT_EMPTY_TITLE), tx, box.cy - 4f, Type.TITLE, c.text, box.r - tx)?.let(::add)
            c.word(Word.HINT_ACTIONS).split('\n').forEachIndexed { i, l -> c.ts.run(l, tx, box.cy + 12f + i * 16f, Type.BODY_SMALL, c.label, box.r - tx)?.let(::add) }
        }
        c.add(io.github.rajivk16.pocketwatch.widget.kit.Element("empty.text", runs))
    }

    private const val SUB_ALPHA = 0.78f
    private const val MS_PER_S = 1000L
}
