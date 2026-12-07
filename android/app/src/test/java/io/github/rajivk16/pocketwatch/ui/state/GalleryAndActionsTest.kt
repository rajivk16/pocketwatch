package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.Run
import io.github.rajivk16.pocketwatch.model.StateSnapshot
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import io.github.rajivk16.pocketwatch.widget.options.Figure
import io.github.rajivk16.pocketwatch.widget.options.Accent
import io.github.rajivk16.pocketwatch.widget.options.GaugeStyle
import io.github.rajivk16.pocketwatch.widget.options.OptionKey
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryAndActionsTest {
    private val now = 1_795_710_060_000L

    // ---------------------------------------------------------------- gallery

    @Test fun galleryCountsAndDefaults() {
        val blue = WidgetOptions(accent = Accent.TERTIARY)
        val g = GalleryModel.of(Kind.entries, placed = { if (it == Kind.VITALS) 2 else 0 }, defaults = { if (it == Kind.PULSE) blue else WidgetOptions() })
        assertEquals(Kind.entries.size, g.items.size)
        assertEquals(2, g.items.first { it.kind == Kind.VITALS }.placed)
        assertEquals(blue, g.items.first { it.kind == Kind.PULSE }.options)
        assertEquals(2, g.placedTotal)
    }

    @Test fun unknownCountsMakeTheTotalUnknown() {
        val g = GalleryModel.of(Kind.entries, placed = { null }, defaults = { WidgetOptions() })
        assertNull(g.placedTotal)
    }

    @Test fun previewsAreLiveOnlyWhenLive() {
        val live = Samples.view(SampleState.LIVE, now)
        val src = GalleryModel.source(live, now)
        assertTrue(src.live)
        assertSame(live, src.view)
        for (s in listOf(SampleState.STALE, SampleState.CONNECTING, SampleState.UNPAIRED, SampleState.OFFLINE)) {
            val other = GalleryModel.source(Samples.view(s, now), now)
            assertFalse(s.name, other.live)
            assertEquals(LaptopState.LIVE, other.view.state)
            assertEquals(Samples.HOST, other.view.stats?.host)
        }
    }

    @Test fun sheetRowsFollowTheSchema() {
        val sheet = OptionSheet(Kind.PULSE, WidgetOptions())
        assertEquals(Kind.PULSE.options, sheet.rows.map { it.key })
        assertEquals(Figure.CPU, sheet.rows.first().chosen)
        assertEquals(Figure.entries, sheet.rows.first().choices)
    }

    @Test fun sheetChoosesResetsAndIgnoresForeignKeys() {
        val sheet = OptionSheet(Kind.CLAUDE, WidgetOptions())
        assertFalse(sheet.changed)
        val red = sheet.choose(OptionKey.ACCENT, Accent.SECONDARY)
        assertTrue(red.changed)
        assertEquals(Accent.SECONDARY, red.options.accent)
        // Claude has no gauge option: choosing one changes nothing.
        assertEquals(red, red.choose(OptionKey.GAUGE, GaugeStyle.BAR))
        assertEquals(sheet.options, red.reset().options)
        // A choice of the wrong type for the key is ignored by the option itself.
        assertEquals(red.options, red.choose(OptionKey.ACCENT, Figure.GPU).options)
    }

    // ---------------------------------------------------------------- actions

    private val live = Samples.view(SampleState.LIVE, now)

    @Test fun readyArmedAndOffline() {
        val m = ActionsModels.of(live, Samples.ARMED_ID, now)
        assertNull(m.empty)
        assertEquals(Trigger.ARMED, m.rows.first { it.action.id == Samples.ARMED_ID }.trigger)
        assertTrue(m.rows.filter { it.action.id != Samples.ARMED_ID }.all { it.trigger == Trigger.READY })
        val stale = ActionsModels.of(Samples.view(SampleState.STALE, now), null, now)
        assertTrue(stale.rows.all { it.trigger == Trigger.OFFLINE })
    }

    @Test fun oneRunAtATime() {
        val running = Samples.view(SampleState.RUNNING, now)
        val m = ActionsModels.of(running, Samples.ARMED_ID, now)
        assertEquals(Trigger.RUNNING, m.rows.first { it.action.id == "tidy" }.trigger)
        assertTrue(m.rows.filter { it.action.id != "tidy" }.all { it.trigger == Trigger.WAIT })
    }

    @Test fun startingBeforeTheLaptopReports() {
        val m = ActionsModels.of(live, null, now, startingId = "review")
        assertEquals(Trigger.STARTING, m.rows.first { it.action.id == "review" }.trigger)
        assertTrue(m.rows.filter { it.action.id != "review" }.all { it.trigger == Trigger.WAIT })
    }

    @Test fun actionsTheLaptopCannotRunAreUnavailableEvenWhenArmedOrIdle() {
        val v = live.copy(actions = live.actions.map { if (it.id == "review") it.copy(available = false) else it })
        val m = ActionsModels.of(v, "review", now)
        assertEquals(Trigger.UNAVAILABLE, m.rows.first { it.action.id == "review" }.trigger)
        assertTrue(m.rows.filter { it.action.id != "review" }.none { it.trigger == Trigger.UNAVAILABLE })
        val stale = ActionsModels.of(Samples.view(SampleState.STALE, now).let { s -> s.copy(actions = v.actions) }, null, now)
        assertEquals(Trigger.UNAVAILABLE, stale.rows.first { it.action.id == "review" }.trigger)
    }

    @Test fun aiFlag() {
        val m = ActionsModels.of(live, null, now)
        assertFalse(m.rows.first { it.action.id == "tidy" }.ai)
        assertTrue(m.rows.first { it.action.id == "free" }.ai)
    }

    @Test fun emptyStates() {
        assertEquals(ActionsEmpty.UNPAIRED, ActionsModels.of(Samples.view(SampleState.UNPAIRED, now), null, now).empty)
        val waiting = Samples.view(SampleState.CONNECTING, now).copy(actions = emptyList())
        assertEquals(ActionsEmpty.WAITING, ActionsModels.of(waiting, null, now).empty)
        assertEquals(ActionsEmpty.NONE, ActionsModels.of(live.copy(actions = emptyList()), null, now).empty)
    }

    @Test fun runPanelProgressAndTail() {
        val out = (1..9).joinToString("\n") { "line $it" } + "\n\n   \n"
        val p = ActionsModels.panel(Run("r", "tidy", "Tidy", Run.STATE_RUNNING, out, ""))
        assertEquals(RunPhase.RUNNING, p.phase)
        assertEquals("line 9", p.progress)
        assertEquals(ActionsModels.TAIL_LINES, p.tail.size)
        assertEquals("line 4", p.tail.first())
        assertTrue(p.cancellable)
        assertNull(p.summary)
    }

    @Test fun runPanelLabelFallsBackToTheId() {
        val p = ActionsModels.panel(Run("r", "tidy", "", "done", "", "Freed 1.2 GB"))
        assertEquals("tidy", p.label)
        assertEquals("Freed 1.2 GB", p.summary)
        assertNull(p.progress)
        assertFalse(p.cancellable)
    }

    @Test fun runPhases() {
        assertEquals(RunPhase.RUNNING, ActionsModels.phase(Run.STATE_RUNNING))
        assertEquals(RunPhase.FAILED, ActionsModels.phase(Run.STATE_FAILED))
        assertEquals(RunPhase.CANCELLED, ActionsModels.phase(Run.STATE_CANCELLED))
        assertEquals(RunPhase.TIMED_OUT, ActionsModels.phase(Run.STATE_TIMEOUT))
        assertEquals(RunPhase.DONE, ActionsModels.phase("done"))
        assertEquals(RunPhase.DONE, ActionsModels.phase("something new"))
    }

    @Test fun blankRunIdShowsNoPanel() {
        val v = live.copy(run = Run("", "", "", "", "", ""))
        assertNull(ActionsModels.of(v, null, now).run)
    }

    @Test fun repairStateMakesActionsOffline() {
        val v = live.copy(snapshot = StateSnapshot(LaptopState.UNAUTHORIZED, now))
        assertTrue(ActionsModels.of(v, null, now).rows.all { it.trigger == Trigger.OFFLINE })
    }
}
