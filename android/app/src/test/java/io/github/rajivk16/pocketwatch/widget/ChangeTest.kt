package io.github.rajivk16.pocketwatch.widget

import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import io.github.rajivk16.pocketwatch.widget.layout.Scene
import io.github.rajivk16.pocketwatch.widget.options.Accent
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Display lists are the change detector: equal inputs give equal lists, and anything shown changes them. */
class ChangeTest {
    private val live = Samples.view(SampleState.LIVE, NOW)
    private val frame = Frame(360f, 190f)
    private val env = testEnv()

    private fun vitals(view: io.github.rajivk16.pocketwatch.data.LaptopView, o: WidgetOptions = WidgetOptions(), at: Long = NOW) =
        Kind.VITALS.compose(Scene(view, o), frame, testEnv(at))

    @Test fun composingTheSameSceneTwiceIsEqual() {
        for (kind in Kind.entries) {
            assertEquals("$kind", kind.compose(Scene(live, WidgetOptions()), frame, env), kind.compose(Scene(live, WidgetOptions()), frame, env))
        }
    }

    @Test fun fieldsAWidgetDoesNotShowDoNotTriggerAPaint() {
        val s = live.stats ?: error("sample has stats")
        assertEquals(vitals(live), vitals(live.copy(stats = s.copy(os = "Linux", diskWriteMbps = 99.0))))
        val p1 = Kind.POWER.compose(Scene(live, WidgetOptions()), Frame(180f, 180f), env)
        val p2 = Kind.POWER.compose(Scene(live.copy(stats = s.copy(cpu = 3.0)), WidgetOptions()), Frame(180f, 180f), env)
        assertEquals(p1, p2)
    }

    @Test fun shownChangesDoTriggerAPaint() {
        val s = live.stats ?: error("sample has stats")
        assertNotEquals(vitals(live), vitals(live.copy(stats = s.copy(cpu = s.cpu + 10))))
        assertNotEquals(vitals(live), vitals(live, WidgetOptions(accent = Accent.TERTIARY)))
        // Sparklines join once the tiles are tall enough (4x3).
        val tall = Frame(360f, 260f)
        fun tallVitals(v: io.github.rajivk16.pocketwatch.data.LaptopView) = Kind.VITALS.compose(Scene(v, WidgetOptions()), tall, env)
        assertNotEquals(tallVitals(live), tallVitals(live.copy(history = live.history.copy(cpu = live.history.cpu.drop(1) + 99.0))))
    }

    @Test fun theBigPulseTurnsBetweenPaints() {
        val a = Kind.VITALS_XL.compose(Scene(live, WidgetOptions()), Frame(360f, 400f), testEnv(NOW))
        val b = Kind.VITALS_XL.compose(Scene(live, WidgetOptions()), Frame(360f, 400f), testEnv(NOW + 1_000L))
        assertNotEquals(a.element("pulse"), b.element("pulse"))
    }

    @Test fun theGatePaintsOnlyChangesAndPacesPasses() {
        val gate = RenderGate()
        val a = vitals(live)
        assertTrue(gate.shouldPrint(1, a))
        assertFalse(gate.shouldPrint(1, a))
        assertTrue(gate.shouldPrint(1, a, look = "night"))
        assertTrue(gate.shouldPrint(2, a))
        gate.invalidate(1)
        assertTrue(gate.shouldPrint(1, a))
        assertEquals(0L, gate.delay(5_000L, urgent = false))
        gate.passed(5_000L)
        assertEquals(1_000L, gate.delay(5_000L, urgent = false))
        assertEquals(400L, gate.delay(5_600L, urgent = false))
        assertEquals(0L, gate.delay(5_600L, urgent = true))
        assertEquals(0L, gate.delay(7_000L, urgent = false))
    }
}
