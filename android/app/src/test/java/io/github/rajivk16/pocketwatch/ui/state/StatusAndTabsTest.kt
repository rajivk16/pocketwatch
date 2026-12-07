package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.StateSnapshot
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusAndTabsTest {
    private val now = 1_795_710_060_000L

    private fun at(state: LaptopState, sinceMs: Long?) =
        Samples.view(SampleState.LIVE, now).copy(snapshot = StateSnapshot(state, sinceMs?.let { now - it }))

    @Test fun statusTable() {
        val rows = listOf(
            Triple(LaptopState.LIVE, 1_000L, StatusKind.LIVE),
            Triple(LaptopState.LIVE, Statuses.LIVE_FOR_MS + 1, StatusKind.STALE),
            Triple(LaptopState.LIVE, null, StatusKind.STALE),
            Triple(LaptopState.CONNECTING, null, StatusKind.CONNECTING),
            Triple(LaptopState.OFFLINE, 10_000L, StatusKind.STALE),
            Triple(LaptopState.OFFLINE, Statuses.STALE_FOR_MS, StatusKind.ASLEEP),
            Triple(LaptopState.OFFLINE, null, StatusKind.ASLEEP),
            Triple(LaptopState.NO_WIFI, 5_000L, StatusKind.OFF_WIFI),
            Triple(LaptopState.UNPAIRED, null, StatusKind.UNPAIRED),
            Triple(LaptopState.UNAUTHORIZED, 1_000L, StatusKind.REPAIR),
            Triple(LaptopState.CERT_CHANGED, 1_000L, StatusKind.REPAIR),
            Triple(LaptopState.LOCKED, 1_000L, StatusKind.LOCKED),
        )
        for ((state, since, kind) in rows) {
            val s = Statuses.of(at(state, since), now)
            assertEquals("$state $since", kind, s.kind)
            assertEquals(since, s.sinceLiveMs)
        }
        assertEquals(LaptopState.entries.toSet(), rows.map { it.first }.toSet())
    }

    @Test fun onlyLiveIsFreshAndCreamStamped() {
        assertTrue(Status(StatusKind.LIVE, 0).fresh)
        assertFalse(Status(StatusKind.LIVE, 0).alarm)
        assertFalse(Status(StatusKind.CONNECTING, null).alarm)
        for (k in listOf(StatusKind.STALE, StatusKind.ASLEEP, StatusKind.REPAIR, StatusKind.LOCKED, StatusKind.OFF_WIFI)) {
            assertFalse(Status(k, 0).fresh)
            assertTrue(Status(k, 0).alarm)
        }
    }

    @Test fun tabsSelectAndDirection() {
        val start = TabState()
        assertEquals(Tab.LIVE, start.current)
        assertEquals(0, start.direction)
        val right = start.select(Tab.ACTIONS)
        assertEquals(Tab.LIVE, right.previous)
        assertEquals(1, right.direction)
        assertEquals(-1, right.select(Tab.WIDGETS).direction)
        assertEquals(right, right.select(Tab.ACTIONS))
    }

    @Test fun backReturnsToLiveThenLeaves() {
        assertEquals(Tab.LIVE, TabState(Tab.LAPTOP).back()?.current)
        assertEquals(-1, TabState(Tab.LAPTOP).back()?.direction)
        assertNull(TabState(Tab.LIVE).back())
    }

    @Test fun restoreFromSavedName() {
        assertEquals(Tab.WIDGETS, TabState.restore("WIDGETS").current)
        assertEquals(Tab.LIVE, TabState.restore(null).current)
        assertEquals(Tab.LIVE, TabState.restore("nonsense").current)
    }
}
