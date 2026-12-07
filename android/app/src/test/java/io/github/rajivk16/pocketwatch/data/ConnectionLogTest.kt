package io.github.rajivk16.pocketwatch.data

import io.github.rajivk16.pocketwatch.model.PollOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionLogTest {
    @Test fun pollsCountMissesAndKeepTheLastGoodLatency() {
        val log = ConnectionLog()
        log.poll(PollOutcome.OK, 1_000, 40)
        log.poll(PollOutcome.UNREACHABLE, 2_000, null)
        log.poll(PollOutcome.UNREACHABLE, 3_000, null)
        val s = log.snapshot()
        assertEquals(3_000L, s.lastPollMs)
        assertEquals(PollOutcome.UNREACHABLE, s.lastOutcome)
        assertEquals(40L, s.lastLatencyMs)
        assertEquals(2, s.misses)
        log.poll(PollOutcome.OK, 4_000, 55)
        assertEquals(0, log.snapshot().misses)
        assertEquals(55L, log.snapshot().lastLatencyMs)
    }

    @Test fun refindStartsAndEnds() {
        val log = ConnectionLog()
        log.refindStarted()
        assertTrue(log.snapshot().refinding)
        log.refindEnded(5_000, "192.168.1.31", 8765)
        val s = log.snapshot()
        assertFalse(s.refinding)
        assertEquals(RefindNote(5_000, "192.168.1.31:8765"), s.refind)
        log.refindEnded(6_000, null)
        assertNull(log.snapshot().refind?.foundAt)
    }

    @Test fun resetForgets() {
        val log = ConnectionLog()
        log.poll(PollOutcome.LOCKED, 1, null)
        log.reset()
        assertEquals(LinkSnapshot(), log.snapshot())
    }
}
