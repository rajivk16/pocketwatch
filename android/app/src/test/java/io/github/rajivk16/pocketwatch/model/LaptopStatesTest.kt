package io.github.rajivk16.pocketwatch.model

import io.github.rajivk16.pocketwatch.model.LaptopState.CERT_CHANGED
import io.github.rajivk16.pocketwatch.model.LaptopState.CONNECTING
import io.github.rajivk16.pocketwatch.model.LaptopState.LIVE
import io.github.rajivk16.pocketwatch.model.LaptopState.LOCKED
import io.github.rajivk16.pocketwatch.model.LaptopState.NO_WIFI
import io.github.rajivk16.pocketwatch.model.LaptopState.OFFLINE
import io.github.rajivk16.pocketwatch.model.LaptopState.UNAUTHORIZED
import io.github.rajivk16.pocketwatch.model.LaptopState.UNPAIRED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaptopStatesTest {
    private val now = 50_000L
    private val seen = 20_000L
    private val onWifi = Environment(paired = true, onWifi = true)
    private val offWifi = Environment(paired = true, onWifi = false)
    private val unpaired = Environment(paired = false, onWifi = true)

    private data class Row(val prev: LaptopState, val env: Environment, val outcome: PollOutcome?, val expected: LaptopState)

    @Test fun transitionTable() {
        val rows = listOf(
            // unpaired always wins
            Row(LIVE, unpaired, PollOutcome.OK, UNPAIRED),
            Row(OFFLINE, unpaired, null, UNPAIRED),
            // off Wi-Fi beats any poll result
            Row(LIVE, offWifi, PollOutcome.OK, NO_WIFI),
            Row(UNAUTHORIZED, offWifi, null, NO_WIFI),
            // poll results
            Row(OFFLINE, onWifi, PollOutcome.OK, LIVE),
            Row(LIVE, onWifi, PollOutcome.UNREACHABLE, OFFLINE),
            Row(LIVE, onWifi, PollOutcome.UNAUTHORIZED, UNAUTHORIZED),
            Row(LIVE, onWifi, PollOutcome.LOCKED, LOCKED),
            Row(LIVE, onWifi, PollOutcome.CERT_MISMATCH, CERT_CHANGED),
            Row(LOCKED, onWifi, PollOutcome.UNREACHABLE, OFFLINE),
            Row(UNAUTHORIZED, onWifi, PollOutcome.OK, LIVE),
            Row(CERT_CHANGED, onWifi, PollOutcome.LOCKED, LOCKED),
            // re-pair states are sticky against silence
            Row(UNAUTHORIZED, onWifi, PollOutcome.UNREACHABLE, UNAUTHORIZED),
            Row(CERT_CHANGED, onWifi, PollOutcome.UNREACHABLE, CERT_CHANGED),
            // no poll made: keep, unless the old state says nothing about the laptop
            Row(LIVE, onWifi, null, LIVE),
            Row(LOCKED, onWifi, null, LOCKED),
            Row(NO_WIFI, onWifi, null, CONNECTING),
            Row(UNPAIRED, onWifi, null, CONNECTING),
            Row(CONNECTING, onWifi, null, CONNECTING),
            // connecting resolves only through a poll; LIVE needs a successful one
            Row(CONNECTING, onWifi, PollOutcome.OK, LIVE),
            Row(CONNECTING, onWifi, PollOutcome.UNREACHABLE, OFFLINE),
            Row(CONNECTING, offWifi, null, NO_WIFI),
        )
        for (r in rows) {
            val next = LaptopStates.next(StateSnapshot(r.prev, seen), r.env, r.outcome, now)
            assertEquals(r.toString(), r.expected, next.state)
        }
    }

    @Test fun liveStampsTheTime() {
        val next = LaptopStates.next(StateSnapshot(OFFLINE, seen), onWifi, PollOutcome.OK, now)
        assertEquals(now, next.lastLiveMs)
        assertEquals(0L, next.sinceLiveMs(now))
    }

    @Test fun otherStatesKeepTheLastLiveTime() {
        for (outcome in listOf(PollOutcome.UNREACHABLE, PollOutcome.LOCKED, PollOutcome.UNAUTHORIZED, null)) {
            val next = LaptopStates.next(StateSnapshot(LIVE, seen), onWifi, outcome, now)
            assertEquals(seen, next.lastLiveMs)
            assertEquals(30_000L, next.sinceLiveMs(now))
        }
        assertEquals(seen, LaptopStates.next(StateSnapshot(LIVE, seen), offWifi, null, now).lastLiveMs)
    }

    @Test fun unpairingForgetsTheLastLiveTime() {
        val next = LaptopStates.next(StateSnapshot(LIVE, seen), unpaired, null, now)
        assertEquals(StateSnapshot.INITIAL, next)
        assertNull(next.sinceLiveMs(now))
    }

    @Test fun sinceLiveNeverGoesNegative() {
        assertEquals(0L, StateSnapshot(LIVE, now).sinceLiveMs(now - 5_000))
    }
}
