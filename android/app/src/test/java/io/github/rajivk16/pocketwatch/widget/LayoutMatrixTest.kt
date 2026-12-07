package io.github.rajivk16.pocketwatch.widget

import io.github.rajivk16.pocketwatch.widget.kit.Box
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import io.github.rajivk16.pocketwatch.widget.layout.Scene
import io.github.rajivk16.pocketwatch.widget.options.Accent
import io.github.rajivk16.pocketwatch.widget.options.Density
import io.github.rajivk16.pocketwatch.widget.options.Figure
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle
import io.github.rajivk16.pocketwatch.widget.options.SparkWindow
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions
import org.junit.Assert.fail
import org.junit.Test

/**
 * The checks every widget must pass, whatever its size, state or options: everything on the canvas, no blank or
 * tiny text, no two elements colliding (an element may sit wholly inside another, as a numeral sits in its tile,
 * but never half over it), every tap target on the canvas, and a spoken description.
 */
object Checks {
    private const val SLACK = 0.05f
    private const val MIN_TEXT = 10f

    /** Every problem in [dl]. */
    fun problems(dl: DisplayList): List<String> {
        val problems = ArrayList<String>()
        for (e in dl.elements) {
            if (!e.bounds.within(dl.w, dl.h, SLACK)) problems += "${e.name} leaves the canvas: ${e.bounds}"
            for (t in e.texts) {
                if (t.text.isBlank()) problems += "${e.name} prints blank text"
                if (t.type.size < MIN_TEXT - SLACK) problems += "${e.name} '${t.text}' set at ${t.type.size} dp (< $MIN_TEXT)"
                if (!t.bounds.within(dl.w, dl.h, SLACK)) problems += "${e.name} '${t.text}' runs off the canvas"
            }
        }
        val list = dl.elements.filter { it.prims.isNotEmpty() }
        for (i in list.indices) for (j in i + 1 until list.size) {
            val a = list[i].bounds
            val b = list[j].bounds
            if (a.overlaps(b, SLACK) && !a.holds(b) && !b.holds(a)) problems += "${list[i].name} $a collides with ${list[j].name} $b"
        }
        for (t in dl.targets) if (!t.box.within(dl.w, dl.h, SLACK)) problems += "target ${t.index} leaves the canvas"
        if (dl.description.isBlank()) problems += "no description"
        return problems
    }

    private fun Box.holds(o: Box) = o.l >= l - SLACK && o.t >= t - SLACK && o.r <= r + SLACK && o.b <= b + SLACK
}

class LayoutMatrixTest {
    private val sizes = listOf(
        Frame(110f, 110f), Frame(120f, 110f), Frame(150f, 150f), Frame(180f, 110f), Frame(180f, 180f),
        Frame(250f, 110f), Frame(250f, 180f), Frame(250f, 250f), Frame(300f, 146f), Frame(360f, 110f),
        Frame(360f, 190f), Frame(360f, 250f), Frame(360f, 400f), Frame(150f, 300f),
    )
    private val pulseSizes = listOf(Frame(70f, 50f), Frame(90f, 70f), Frame(150f, 60f), Frame(180f, 80f))
    private val options = listOf(
        WidgetOptions(),
        WidgetOptions(accent = Accent.TERTIARY, gauge = GaugeStyle.BAR, density = Density.COMPACT, window = SparkWindow.S30),
        WidgetOptions(accent = Accent.SECONDARY, gauge = GaugeStyle.WAVE, window = SparkWindow.S120),
    )

    @Test fun everyWidgetFitsEverySizeStateAndOption() {
        val failures = ArrayList<String>()
        var cases = 0
        for (kind in Kind.entries) {
            val frames = if (kind == Kind.PULSE) pulseSizes + sizes else sizes
            val figures = if (kind == Kind.PULSE) Figure.entries else listOf(Figure.CPU)
            for (f in frames) for (state in SampleState.entries) for (o in options) for (fig in figures) {
                val armed = if (state == SampleState.RUNNING) Samples.ARMED_ID else null
                val scene = Scene(Samples.view(state, NOW), o.copy(figure = fig), armed)
                val dl = kind.compose(scene, f, testEnv())
                cases++
                val p = Checks.problems(dl)
                if (p.isNotEmpty()) p.forEach { failures += "$kind ${f.w.toInt()}x${f.h.toInt()} $state ${o.accent}/${o.gauge}/${o.density} $fig: $it" }
            }
        }
        if (failures.isNotEmpty()) {
            java.io.File("build/matrix-failures.txt").writeText(failures.joinToString("\n"))
            fail("${failures.size} problems in $cases cases (all in build/matrix-failures.txt):\n  " + failures.take(MAX_SHOWN).joinToString("\n  "))
        }
    }

    @Test fun narrowRadiusAndWideRadiusBothFit() {
        for (r in listOf(8f, 16f, 28f, 36f)) for (kind in Kind.entries) {
            val dl = kind.compose(Scene(Samples.view(SampleState.LIVE, NOW), WidgetOptions()), kind.preview, testEnv(radius = r))
            val p = Checks.problems(dl)
            if (p.isNotEmpty()) fail("$kind at radius $r: ${p.first()}")
        }
    }

    private companion object {
        const val MAX_SHOWN = 40
    }
}
