package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.StateSnapshot
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveModelsTest {
    private val now = 1_795_710_060_000L

    @Test fun liveSampleFillsEverySection() {
        val view = Samples.view(SampleState.LIVE, now)
        val m = LiveModels.of(view, now)
        assertFalse(m.poster)
        assertTrue(m.status.fresh)
        val d = requireNotNull(m.dashboard)
        assertEquals(view.stats?.cpu, d.cpu.meter.percent)
        assertEquals(view.history.cpu, d.cpu.meter.history)
        assertEquals("3.4", d.cpu.ghz)
        assertEquals(241, d.cpu.procs)
        assertEquals("16 GB", d.ram.total)
        assertNotNull(d.gpu)
        assertEquals(61, d.gpu?.tempC)
        assertNotNull(d.net)
        assertEquals(view.history.netDownKbps, d.net?.downKbps)
        assertEquals(12, d.cores.size)
        assertEquals(3, d.top.size)
        assertEquals("chrome", d.top.first().name)
        assertEquals("1.8 GB", d.top.first().memory)
        assertEquals(2, d.claude.working)
        assertEquals(5, d.claude.open)
        assertTrue(d.claude.sessions.first().working)
        assertEquals("Windows 11", d.os)
        assertEquals(84, d.power.percent)
        assertEquals("2h 6m", d.power.left)
        assertEquals("2d 3h", d.power.uptime)
    }

    @Test fun oldAgentDropsOptionalSections() {
        val d = requireNotNull(LiveModels.of(Samples.view(SampleState.EMPTY, now), now).dashboard)
        assertNull(d.gpu)
        assertNull(d.net)
        assertNull(d.disk)
        assertNull(d.cpu.ghz)
        assertNull(d.cpu.procs)
        assertNull(d.ram.swap)
        assertNull(d.power.percent)
        assertTrue(d.cores.isEmpty())
        assertTrue(d.top.isEmpty())
        assertTrue(d.claude.sessions.isEmpty())
    }

    @Test fun staleReadingsStayButAreNotFresh() {
        val m = LiveModels.of(Samples.view(SampleState.STALE, now), now)
        assertNotNull(m.dashboard)
        assertFalse(m.status.fresh)
        assertEquals(StatusKind.ASLEEP, m.status.kind)
    }

    @Test fun postersWhenNothingToShow() {
        for (state in listOf(SampleState.CONNECTING, SampleState.OFFLINE, SampleState.UNPAIRED)) {
            assertTrue(state.name, LiveModels.of(Samples.view(state, now), now).poster)
        }
    }

    @Test fun repairIsAPosterEvenWithOldNumbers() {
        val m = LiveModels.of(Samples.view(SampleState.REPAIR, now), now)
        assertTrue(m.poster)
        assertEquals(StatusKind.REPAIR, m.status.kind)
    }

    @Test fun offWifiKeepsTheLastNumbers() {
        val view = Samples.view(SampleState.LIVE, now).copy(snapshot = StateSnapshot(LaptopState.NO_WIFI, now - 1_000))
        val m = LiveModels.of(view, now)
        assertFalse(m.poster)
        assertEquals(StatusKind.OFF_WIFI, m.status.kind)
    }

    @Test fun hostFallsBackToTheLaptopName() {
        val view = Samples.view(SampleState.LIVE, now)
        val blank = view.copy(stats = view.stats?.copy(host = ""))
        assertEquals(view.laptop?.name, LiveModels.of(blank, now).dashboard?.host)
    }

    @Test fun formatters() {
        assertEquals("3.4", LiveModels.ghz(3400))
        assertEquals("0.8", LiveModels.ghz(800))
        assertEquals("9.8 GB", LiveModels.gigabytes(9.8))
        assertEquals("512 MB", LiveModels.gigabytes(0.5))
    }
}
