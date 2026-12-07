package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.ConnectionLog
import io.github.rajivk16.pocketwatch.data.LinkSnapshot
import io.github.rajivk16.pocketwatch.model.Environment
import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.LaptopStates
import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.Route
import io.github.rajivk16.pocketwatch.model.StateSnapshot
import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Card
import io.github.rajivk16.pocketwatch.widget.layout.SampleState
import io.github.rajivk16.pocketwatch.widget.layout.Samples
import io.github.rajivk16.pocketwatch.widget.layout.Scene
import io.github.rajivk16.pocketwatch.widget.layout.Stamps
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions
import io.github.rajivk16.pocketwatch.widget.testEnv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure view-state of the remote (Tailscale) route: state machine, stamp, diagnostics, advice, widget stamp. */
class RemoteStatusTest {
    private val now = 1_795_710_060_000L
    private val live = Samples.view(SampleState.LIVE, now)
    private val remoteLaptop = requireNotNull(live.laptop).withAlternate(ALT)

    private fun liveVia(route: Route) =
        live.copy(laptop = remoteLaptop, snapshot = StateSnapshot(LaptopState.LIVE, now - 1_000, route))

    private fun line(d: Diagnostics, c: Check) = d.lines.firstOrNull { it.check == c }

    @Test fun offWifiIsNoWifiOnlyWithoutAnAlternate() {
        val prev = StateSnapshot(LaptopState.LIVE, now - 1_000)
        val noAlt = LaptopStates.next(prev, Environment(paired = true, onWifi = false), null, now)
        assertEquals(LaptopState.NO_WIFI, noAlt.state)
        val withAlt = LaptopStates.next(prev, Environment(paired = true, onWifi = false, remote = true), PollOutcome.OK, now, Route.REMOTE)
        assertEquals(StateSnapshot(LaptopState.LIVE, now, Route.REMOTE), withAlt)
        assertTrue(withAlt.liveRemote)
        val missed = LaptopStates.next(withAlt, Environment(true, onWifi = false, remote = true), PollOutcome.UNREACHABLE, now + 5_000)
        assertEquals(LaptopState.OFFLINE, missed.state)
        assertFalse(missed.liveRemote)
        assertEquals(Route.REMOTE, missed.route) // where the last answer came from stays known
        val back = LaptopStates.next(missed, Environment(true, true, remote = true), PollOutcome.OK, now + 6_000, Route.LAN)
        assertFalse(back.liveRemote)
    }

    @Test fun stampSaysRemoteOnlyWhileLiveThroughTheAlternate() {
        assertTrue(Statuses.of(liveVia(Route.REMOTE), now).remote)
        assertEquals(StatusKind.LIVE, Statuses.of(liveVia(Route.REMOTE), now).kind)
        assertFalse(Statuses.of(liveVia(Route.LAN), now).remote)
        val old = liveVia(Route.REMOTE).copy(snapshot = StateSnapshot(LaptopState.LIVE, now - Statuses.LIVE_FOR_MS - 1, Route.REMOTE))
        assertEquals(StatusKind.STALE, Statuses.of(old, now).kind)
        assertFalse(Statuses.of(old, now).remote)
    }

    @Test fun diagnosticsNameTheAnsweringAddressAndItsRoundTrip() {
        val log = ConnectionLog()
        log.poll(PollOutcome.OK, now - 500, 180, Route.REMOTE, ALT)
        val d = LaptopModels.diagnostics(liveVia(Route.REMOTE), onWifi = false, link = log.snapshot(), nowMs = now)
        assertEquals(RouteNote.TAILSCALE, line(d, Check.ROUTE)?.route)
        assertEquals(ALT, line(d, Check.ROUTE)?.value)
        assertEquals(Health.GOOD, line(d, Check.ROUTE)?.health)
        assertEquals("180 ms", line(d, Check.LATENCY)?.value)
        assertEquals(ALT, line(d, Check.REMOTE_ADDRESS)?.value)
        assertEquals(Health.NEUTRAL, line(d, Check.WIFI)?.health) // off Wi-Fi is fine with a remote address
        assertNull(d.advice)

        log.poll(PollOutcome.OK, now, 12, Route.LAN, "192.168.1.20")
        val lan = LaptopModels.diagnostics(liveVia(Route.LAN), true, log.snapshot(), now)
        assertEquals(RouteNote.LAN, line(lan, Check.ROUTE)?.route)
        assertEquals("192.168.1.20", line(lan, Check.ROUTE)?.value)
    }

    @Test fun aFailedPollKeepsTheLastAnsweringAddress() {
        val log = ConnectionLog()
        log.poll(PollOutcome.OK, now - 5_000, 90, Route.REMOTE, ALT)
        log.poll(PollOutcome.UNREACHABLE, now, null, Route.LAN, "192.168.1.20")
        assertEquals(Route.REMOTE, log.snapshot().lastRoute)
        assertEquals(ALT, log.snapshot().lastHost)
        assertEquals(1, log.snapshot().misses)
    }

    @Test fun routeNotes() {
        assertEquals(RouteNote.NONE, LaptopModels.routeNote(null, ALT))
        assertEquals(RouteNote.LAN, LaptopModels.routeNote(Route.LAN, "192.168.1.20"))
        assertEquals(RouteNote.TAILSCALE, LaptopModels.routeNote(Route.REMOTE, ALT))
        assertEquals(RouteNote.REMOTE, LaptopModels.routeNote(Route.REMOTE, "10.0.2.2"))
    }

    @Test fun noRouteLineBeforeTheFirstAnswerAndNotSetWithoutAnAlternate() {
        val d = LaptopModels.diagnostics(live, true, LinkSnapshot(), now)
        assertNull(line(d, Check.ROUTE))
        assertNull(line(d, Check.REMOTE_ADDRESS)?.value)
    }

    @Test fun adviceOffWifiDependsOnTheRemoteAddress() {
        assertEquals(Advice.JOIN_WIFI, LaptopModels.advice(StatusKind.ASLEEP, onWifi = false, remote = false))
        assertEquals(Advice.CHECK_TAILSCALE, LaptopModels.advice(StatusKind.ASLEEP, onWifi = false, remote = true))
        assertEquals(Advice.CHECK_TAILSCALE, LaptopModels.advice(StatusKind.CONNECTING, onWifi = false, remote = true))
        assertNull(LaptopModels.advice(StatusKind.LIVE, onWifi = false, remote = true))
        assertEquals(Advice.REPAIR, LaptopModels.advice(StatusKind.REPAIR, onWifi = false, remote = true))
        assertEquals(Advice.WAKE_LAPTOP, LaptopModels.advice(StatusKind.ASLEEP, onWifi = true, remote = true))
    }

    @Test fun widgetStampSaysRemote() {
        fun stamps(route: Route) = Stamps.texts(Card(Scene(liveVia(route), WidgetOptions()), Frame(360f, 190f), testEnv(now)))
        val remote = stamps(Route.REMOTE)
        assertTrue(remote.first(), remote.first().startsWith("Remote ·"))
        assertTrue(remote.contains("Live · remote"))
        assertEquals("Live", remote.last())
        assertFalse(stamps(Route.LAN).any { "emote" in it })
    }

    private companion object {
        const val ALT = "100.101.102.103"
    }
}
