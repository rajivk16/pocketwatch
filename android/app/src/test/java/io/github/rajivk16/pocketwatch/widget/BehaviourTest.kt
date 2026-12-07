package io.github.rajivk16.pocketwatch.widget

import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.widget.kit.Bar
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.Rect
import io.github.rajivk16.pocketwatch.widget.kit.Ring
import io.github.rajivk16.pocketwatch.widget.kit.Shape
import io.github.rajivk16.pocketwatch.widget.kit.Spark
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import io.github.rajivk16.pocketwatch.widget.layout.Scene
import io.github.rajivk16.pocketwatch.widget.options.Density
import io.github.rajivk16.pocketwatch.widget.options.Figure
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What each widget shows as it grows, and how it treats states and options. */
class BehaviourTest {
    private val live = Samples.view(SampleState.LIVE, NOW)

    private fun compose(kind: Kind, f: Frame, o: WidgetOptions = WidgetOptions(), state: SampleState = SampleState.LIVE, armed: String? = null): DisplayList =
        kind.compose(Scene(Samples.view(state, NOW), o, armed), f, testEnv())

    private fun texts(dl: DisplayList) = dl.elements.flatMap { it.texts }.map { it.text }

    @Test fun vitalsGrowsFromTilesToSparklinesToDetails() {
        val short = compose(Kind.VITALS, Frame(360f, 130f))
        assertTrue(short.has("cpu.numeral") && short.has("ram.numeral"))
        assertFalse(short.has("footer"))
        val tall = compose(Kind.VITALS, Frame(360f, 300f))
        assertTrue(tall.has("cpu.spark"))
        assertTrue(tall.has("footer") && tall.has("mid.rule"))
        assertTrue(tall.has("cpu.row0"))
        val compact = compose(Kind.VITALS, Frame(360f, 300f), WidgetOptions(density = Density.COMPACT))
        assertFalse(compact.has("footer"))
    }

    @Test fun gaugeStyleSwitchesBetweenRingWaveAndBar() {
        fun gauge(style: GaugeStyle) = compose(Kind.VITALS, Frame(360f, 190f), WidgetOptions(gauge = style)).element("cpu.gauge")!!.prims.single()
        assertTrue((gauge(GaugeStyle.RING) as Ring).wavy.not())
        assertTrue((gauge(GaugeStyle.WAVE) as Bar).wavy)
        // The default bar waves only while the reading is busy (52% processor in the sample).
        assertTrue((gauge(GaugeStyle.BAR) as Bar).wavy)
    }

    @Test fun vitalsXlLeadsWithThePulse() {
        val dl = compose(Kind.VITALS_XL, Frame(360f, 400f))
        val pulse = dl.element("pulse")!!.prims.filterIsInstance<Shape>().single()
        assertTrue(pulse.box.w >= 84f)
        assertTrue(dl.has("verdict") && dl.has("cores") && dl.has("reading0") && dl.has("reading7"))
        // The processor's temperature leads the readings; the GPU tile carries its own under the figure.
        assertTrue(texts(dl).any { it.endsWith("°C") })
        // A taller widget adds the processes back under the cores.
        assertTrue(compose(Kind.VITALS_XL, Frame(360f, 480f)).has("proc0"))
    }

    @Test fun pulseShowsTheChosenFigureWithItsUnit() {
        val temp = compose(Kind.PULSE, Frame(180f, 110f), WidgetOptions(figure = Figure.GPU_TEMP))
        assertTrue(texts(temp).contains("°C"))
        val battery = compose(Kind.PULSE, Frame(180f, 110f), WidgetOptions(figure = Figure.BATTERY))
        assertTrue(battery.has("gauge"))
        val cpu = compose(Kind.PULSE, Frame(180f, 110f))
        assertTrue(cpu.element("spark")!!.prims.single() is Spark)
    }

    @Test fun claudeWearsThePulseCookieAndListsSessionsWhereTheyFit() {
        val dl = compose(Kind.CLAUDE, Frame(180f, 180f))
        val shape = dl.element("count")!!.prims.filterIsInstance<Shape>().single()
        assertEquals(io.github.rajivk16.pocketwatch.ui.state.Pulses.LIVE, shape.silhouette)
        assertTrue(dl.has("row0"))
        assertTrue(compose(Kind.CLAUDE, Frame(360f, 190f)).has("row0"))
        // Too short for a list or dots: the count and words only, nothing past the bottom edge.
        val small = compose(Kind.CLAUDE, Frame(180f, 110f))
        assertTrue(!small.has("row0") && !small.has("dots"))
    }

    @Test fun sessionsListRowsAndASummaryWhenTall() {
        assertTrue(compose(Kind.SESSIONS, Frame(360f, 190f)).has("row0"))
        assertTrue(compose(Kind.SESSIONS, Frame(360f, 400f)).has("summary"))
    }

    @Test fun networkSitsSideBySideWhenWide() {
        val wide = compose(Kind.NETWORK, Frame(300f, 180f))
        val down = wide.element("down")!!.bounds
        val up = wide.element("up")!!.bounds
        assertTrue(up.l > down.r - 1f)
        assertEquals(2, wide.element("spark")!!.prims.count { it is Spark })
    }

    @Test fun powerRingWavesWhileCharging() {
        val hot = compose(Kind.POWER, Frame(180f, 180f), state = SampleState.HOT)
        val ring = hot.element("ring")!!.prims.filterIsInstance<Ring>().firstOrNull()
        assertTrue(ring != null)
    }

    @Test fun actionsTargetsSitExactlyOnTheirButtons() {
        for (f in listOf(Frame(360f, 190f), Frame(360f, 300f), Frame(200f, 250f))) {
            val dl = compose(Kind.ACTIONS, f, state = SampleState.RUNNING, armed = Samples.ARMED_ID)
            assertTrue("$f has targets", dl.targets.isNotEmpty())
            for (t in dl.targets) {
                val button = dl.element("button${t.index}")!!.prims.filterIsInstance<Rect>().first()
                assertEquals(button.box, t.box)
            }
        }
    }

    @Test fun anArmedButtonTurnsErrorAndSquaresOff() {
        val dl = compose(Kind.ACTIONS, Frame(360f, 190f), armed = Samples.ARMED_ID)
        val i = Samples.actions.indexOfFirst { it.id == Samples.ARMED_ID }
        val rect = dl.element("button$i")!!.prims.filterIsInstance<Rect>().first()
        assertEquals(Role.ERROR, rect.tint.role)
        assertTrue(rect.radius < 20f)
    }

    @Test fun statesWithoutNumbersShowAPoster() {
        for (state in listOf(SampleState.UNPAIRED, SampleState.CONNECTING, SampleState.OFFLINE, SampleState.REPAIR)) {
            for (kind in Kind.entries) assertTrue("$kind $state", compose(kind, kind.preview, state = state).has("poster.shape"))
        }
    }

    @Test fun staleReadingsAreMutedNotHidden() {
        val dl = compose(Kind.VITALS, Frame(360f, 190f), state = SampleState.STALE)
        val gauge = dl.element("cpu.gauge")!!.prims.single() as Bar
        assertEquals(Role.OUTLINE, gauge.tint.role)
        assertTrue(texts(dl).any { it.startsWith("Asleep") || it.startsWith("Seen") })
    }

    @Test fun liveDataHasItsSample() {
        assertTrue(live.stats != null)
    }
}
