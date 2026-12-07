package io.github.rajivk16.pocketwatch.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaceTest {
    @Test fun theFirstCallIsAlwaysDueWhateverTheClockReads() {
        // Regression: a "last run" sentinel of Long.MIN_VALUE overflowed (now - MIN_VALUE < 0) and nothing ever ran.
        assertTrue(Pace(900).due(0))
        assertTrue(Pace(900).due(1_733_000_000_000))
        assertTrue(Pace(900).due(-5))
    }

    @Test fun dueOncePerInterval() {
        val p = Pace(900)
        assertTrue(p.due(10_000))
        assertFalse(p.due(10_500))
        assertFalse(p.due(10_899))
        assertTrue(p.due(10_900))
        assertFalse(p.due(11_000))
    }

    @Test fun aClockThatJumpsBackIsDueAgain() {
        val p = Pace(900)
        assertTrue(p.due(50_000))
        assertTrue(p.due(1_000)) // the wall clock was set back: do not stall for 49 s
    }
}
