package io.github.rajivk16.pocketwatch.data

import io.github.rajivk16.pocketwatch.model.ActionInfo
import io.github.rajivk16.pocketwatch.model.Environment
import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.StateSnapshot
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.net.FakeClock
import io.github.rajivk16.pocketwatch.net.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaptopRepositoryTest {
    private val clock = FakeClock()
    private val posted = ArrayList<() -> Unit>()
    private val repo = LaptopRepository({ posted += it }, clock)
    private val live = Environment(paired = true, onWifi = true)

    private fun stats(cpu: Double, gpu: Boolean = false) = Stats(
        host = "L", cpu = cpu, ram = cpu / 2, ramUsedGb = 0.0, ramTotalGb = 0.0, disk = null, battery = null,
        plugged = null, uptimeS = 0, claudeTotal = 0, claudeActive = 0, topProc = "",
        netDownKbps = cpu * 10, netUpKbps = null, gpu = if (gpu) Stats.Gpu("G", cpu, 0, 0, null) else null,
    )

    private fun drain() {
        val jobs = posted.toList()
        posted.clear()
        jobs.forEach { it() }
    }

    @Test fun pairingStartsAtConnectingNotLive() {
        repo.setPaired(Fixtures.laptop)
        val v = repo.view()
        assertEquals(LaptopState.CONNECTING, v.state)
        assertNull(v.stats)
        assertNull(v.snapshot.lastLiveMs)
        assertTrue(repo.isPaired)
    }

    @Test fun aSuccessfulPollMakesItLiveWithData() {
        repo.setPaired(Fixtures.laptop)
        repo.applyPoll(live, PollOutcome.OK, stats(10.0))
        val v = repo.view()
        assertEquals(LaptopState.LIVE, v.state)
        assertEquals(10.0, v.stats?.cpu)
        assertEquals(clock.now, v.snapshot.lastLiveMs)
    }

    @Test fun failedPollsKeepTheLastReadingAndHistory() {
        repo.setPaired(Fixtures.laptop)
        repo.applyPoll(live, PollOutcome.OK, stats(10.0))
        clock.now += 60_000
        repo.applyPoll(live, PollOutcome.UNREACHABLE, null)
        val v = repo.view()
        assertEquals(LaptopState.OFFLINE, v.state)
        assertEquals(10.0, v.stats?.cpu)
        assertEquals(60_000L, v.snapshot.sinceLiveMs(clock.now))
        assertEquals(listOf(10.0), v.history.cpu)
    }

    @Test fun historyIsCappedAtOneHundredTwentySamples() {
        repo.setPaired(Fixtures.laptop)
        for (i in 1..300) repo.applyPoll(live, PollOutcome.OK, stats(i.toDouble() % 100, gpu = i > 250))
        val h = repo.view().history
        assertEquals(LaptopRepository.HISTORY_SIZE, h.cpu.size)
        assertEquals(LaptopRepository.HISTORY_SIZE, h.ram.size)
        assertEquals(LaptopRepository.HISTORY_SIZE, h.netDownKbps.size)
        assertEquals((181..300).map { it.toDouble() % 100 }, h.cpu)
        assertTrue(h.netUpKbps.isEmpty()) // never reported
        assertEquals(50, h.gpu.size) // only polls that reported a GPU
    }

    @Test fun anUnusablePollDoesNotAddHistory() {
        repo.setPaired(Fixtures.laptop)
        repo.applyPoll(live, PollOutcome.UNREACHABLE, stats(50.0))
        repo.applyPoll(live, null, null)
        assertTrue(repo.view().history.cpu.isEmpty())
    }

    @Test fun repairingForgetsThePreviousLaptop() {
        repo.setPaired(Fixtures.laptop)
        repo.applyPoll(live, PollOutcome.OK, stats(10.0))
        repo.setActions(listOf(ActionInfo("a", "A", "", "builtin", null, 1)))
        repo.setPaired(null)
        val v = repo.view()
        assertEquals(StateSnapshot.INITIAL, v.snapshot)
        assertNull(v.stats)
        assertTrue(v.history.cpu.isEmpty() && v.actions.isEmpty())
        assertFalse(repo.isPaired)
    }

    @Test fun addressChangesKeepEverythingElse() {
        repo.setPaired(Fixtures.laptop)
        repo.applyPoll(live, PollOutcome.OK, stats(10.0))
        repo.setAddress("192.168.1.77", 8766)
        val v = repo.view()
        assertEquals("192.168.1.77", v.laptop?.host)
        assertEquals(8766, v.laptop?.port)
        assertEquals(Fixtures.FP, v.laptop?.fingerprint)
        assertEquals(LaptopState.LIVE, v.state)
    }

    @Test fun listenersHearEveryChangeThroughThePoster() {
        val seen = ArrayList<LaptopState>()
        val l = LaptopRepository.Listener { seen += it.state }
        repo.addListener(l)
        repo.setPaired(Fixtures.laptop)
        repo.applyPoll(live, PollOutcome.OK, stats(1.0))
        assertTrue(seen.isEmpty()) // nothing delivered until the poster runs
        drain()
        assertEquals(listOf(LaptopState.CONNECTING, LaptopState.LIVE), seen)
        repo.removeListener(l)
        repo.setRun(null)
        drain()
        assertEquals(2, seen.size)
    }

    @Test fun noListenersMeansNothingPosted() {
        repo.setPaired(Fixtures.laptop)
        assertTrue(posted.isEmpty())
    }

    @Test fun foregroundInterestCounts() {
        assertFalse(repo.hasInterest)
        repo.acquireInterest(); repo.acquireInterest()
        repo.releaseInterest()
        assertTrue(repo.hasInterest)
        repo.releaseInterest(); repo.releaseInterest()
        assertFalse(repo.hasInterest)
        repo.acquireInterest()
        assertTrue(repo.hasInterest) // an extra release never drove it negative
    }

    @Test fun concurrentPollsAndReadsStayConsistent() {
        repo.setPaired(Fixtures.laptop)
        val writer = Thread { repeat(5_000) { repo.applyPoll(live, PollOutcome.OK, stats((it % 100).toDouble())) } }
        writer.start()
        repeat(2_000) {
            val h = repo.view().history
            assertTrue(h.cpu.size <= LaptopRepository.HISTORY_SIZE && h.cpu.size == h.ram.size)
        }
        writer.join()
        assertEquals(LaptopRepository.HISTORY_SIZE, repo.view().history.cpu.size)
    }
}
