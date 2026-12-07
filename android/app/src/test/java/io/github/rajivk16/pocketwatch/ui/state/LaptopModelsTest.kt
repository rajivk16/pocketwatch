package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.LinkSnapshot
import io.github.rajivk16.pocketwatch.data.RefindNote
import io.github.rajivk16.pocketwatch.model.Device
import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.StateSnapshot
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaptopModelsTest {
    private val now = 1_795_710_060_000L
    private val live = Samples.view(SampleState.LIVE, now)

    private fun line(d: Diagnostics, c: Check) = d.lines.first { it.check == c }

    @Test fun healthyLink() {
        val link = LinkSnapshot(lastPollMs = now - 1_000, lastOutcome = PollOutcome.OK, lastLatencyMs = 42)
        val d = LaptopModels.diagnostics(live, onWifi = true, link = link, nowMs = now)
        assertNull(d.advice)
        assertEquals(Health.GOOD, line(d, Check.WIFI).health)
        assertEquals("192.168.1.20:8765", line(d, Check.ADDRESS).value)
        assertEquals("now", line(d, Check.LAST_ANSWER).value)
        assertEquals(Health.GOOD, line(d, Check.LAST_ANSWER).health)
        assertEquals("42 ms", line(d, Check.LATENCY).value)
        assertEquals(PollNote.OK, line(d, Check.LAST_POLL).poll)
        assertEquals(FindNote.NEVER, line(d, Check.DISCOVERY).find)
    }

    @Test fun slowRoundTripWarns() {
        val d = LaptopModels.diagnostics(live, true, LinkSnapshot(lastLatencyMs = 900), now)
        assertEquals(Health.WARN, line(d, Check.LATENCY).health)
    }

    @Test fun offWifiSaysJoinWifi() {
        val view = live.copy(snapshot = StateSnapshot(LaptopState.NO_WIFI, now - 60_000))
        val d = LaptopModels.diagnostics(view, onWifi = false, link = LinkSnapshot(), nowMs = now)
        assertEquals(Health.BAD, line(d, Check.WIFI).health)
        assertEquals(Advice.JOIN_WIFI, d.advice)
        assertEquals("1 min", line(d, Check.LAST_ANSWER).value)
    }

    @Test fun unreachableAfterAMissedSearch() {
        val view = Samples.view(SampleState.STALE, now)
        val link = LinkSnapshot(lastPollMs = now, lastOutcome = PollOutcome.UNREACHABLE, misses = 4, refind = RefindNote(now - 5_000, null))
        val d = LaptopModels.diagnostics(view, true, link, now)
        assertEquals(Advice.WAKE_LAPTOP, d.advice)
        assertEquals(PollNote.NO_ANSWER, line(d, Check.LAST_POLL).poll)
        assertEquals(Health.WARN, line(d, Check.LAST_POLL).health)
        assertEquals(FindNote.MISSED, line(d, Check.DISCOVERY).find)
        assertEquals(Health.WARN, line(d, Check.DISCOVERY).health)
    }

    @Test fun searchStates() {
        val searching = LaptopModels.diagnostics(live, true, LinkSnapshot(refinding = true), now)
        assertEquals(FindNote.SEARCHING, line(searching, Check.DISCOVERY).find)
        val found = LaptopModels.diagnostics(live, true, LinkSnapshot(refind = RefindNote(now, "192.168.1.31:8765")), now)
        assertEquals(FindNote.FOUND, line(found, Check.DISCOVERY).find)
        assertEquals("192.168.1.31:8765", line(found, Check.DISCOVERY).value)
    }

    @Test fun refusalsAndCertificates() {
        val repair = live.copy(snapshot = StateSnapshot(LaptopState.UNAUTHORIZED, now - 5_000))
        val d = LaptopModels.diagnostics(repair, true, LinkSnapshot(lastPollMs = now, lastOutcome = PollOutcome.UNAUTHORIZED), now)
        assertEquals(Advice.REPAIR, d.advice)
        assertEquals(Health.BAD, line(d, Check.LAST_POLL).health)
        val cert = LaptopModels.diagnostics(live, true, LinkSnapshot(lastOutcome = PollOutcome.CERT_MISMATCH), now)
        assertEquals(PollNote.OTHER_CERT, line(cert, Check.LAST_POLL).poll)
        val locked = LaptopModels.diagnostics(live, true, LinkSnapshot(lastOutcome = PollOutcome.LOCKED), now)
        assertEquals(PollNote.LOCKED, line(locked, Check.LAST_POLL).poll)
    }

    @Test fun adviceTable() {
        assertNull(LaptopModels.advice(StatusKind.LIVE, true))
        assertNull(LaptopModels.advice(StatusKind.UNPAIRED, false))
        assertEquals(Advice.PATIENCE, LaptopModels.advice(StatusKind.CONNECTING, true))
        assertEquals(Advice.WAKE_LAPTOP, LaptopModels.advice(StatusKind.ASLEEP, true))
        assertEquals(Advice.WAKE_LAPTOP, LaptopModels.advice(StatusKind.STALE, true))
        assertEquals(Advice.JOIN_WIFI, LaptopModels.advice(StatusKind.OFF_WIFI, true))
        assertEquals(Advice.JOIN_WIFI, LaptopModels.advice(StatusKind.REPAIR, false))
        assertEquals(Advice.WAIT, LaptopModels.advice(StatusKind.LOCKED, true))
    }

    @Test fun neverAnsweredYet() {
        val connecting = Samples.view(SampleState.CONNECTING, now)
        val d = LaptopModels.diagnostics(connecting, true, LinkSnapshot(), now)
        assertNull(line(d, Check.LAST_ANSWER).value)
        assertEquals(Health.NEUTRAL, line(d, Check.LAST_ANSWER).health)
        assertEquals(PollNote.NONE, line(d, Check.LAST_POLL).poll)
        assertEquals(Advice.PATIENCE, d.advice)
    }

    @Test fun devicesThisPhoneFirstThenMostRecent() {
        val nowS = now / 1000
        val list = listOf(
            Device("old", "Old tablet", 1, nowS - 86_400 * 3, false),
            Device("me", "Pixel 8", 1, nowS - 5, true),
            Device("new", "Work phone", 1, nowS - 120, false),
            Device("never", "Legacy phone", 1, null, false),
        )
        val rows = LaptopModels.devices(list, now)
        assertEquals(listOf("me", "new", "old", "never"), rows.map { it.id })
        assertEquals(true, rows.first().thisPhone)
        assertEquals("now", rows.first().lastSeen)
        assertEquals("2 min", rows[1].lastSeen)
        assertEquals("3 d", rows[2].lastSeen)
        assertNull(rows[3].lastSeen)
    }
}
