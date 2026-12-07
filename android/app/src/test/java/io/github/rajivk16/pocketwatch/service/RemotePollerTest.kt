package io.github.rajivk16.pocketwatch.service

import io.github.rajivk16.pocketwatch.data.ConnectionLog
import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.model.Hello
import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.Route
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.net.FakeClock
import io.github.rajivk16.pocketwatch.net.Fixtures
import io.github.rajivk16.pocketwatch.net.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two-address policy: LAN first on Wi-Fi, the alternate (Tailscale) address when LAN fails or off Wi-Fi. */
class RemotePollerTest {
    private val clock = FakeClock()
    private val agent = FakeAgent()
    private val repo = LaptopRepository({ it() }, clock)
    private val log = ConnectionLog()
    private val hellos = ArrayList<Hello>()
    private var rediscoveries = 0

    private class Conditions(
        override var screenOn: Boolean = true,
        override var onWifi: Boolean = true,
        override var interested: Boolean = true,
    ) : Poller.Conditions

    private val conditions = Conditions()
    private val poller = Poller(agent, repo, conditions, clock, rediscover = { rediscoveries++ }, onActions = {}, log = log, onHello = { hellos += it })

    private val ok: Reply<Stats> = Reply.Ok(FakeAgent.sample())

    private fun paired(alternate: String? = ALT) = repo.setPaired(Fixtures.laptop.withAlternate(alternate))

    /** LAN answers [lan], the alternate answers [remote]. */
    private fun answers(lan: Reply<Stats>, remote: Reply<Stats>) {
        agent.byRoute = { if (it == Route.LAN) lan else remote }
    }

    @Test fun onWifiTheLanAddressIsTriedFirstAndAloneWhenItAnswers() {
        paired()
        answers(ok, Reply.Unreachable)
        assertEquals(Poller.LIVE_MS, poller.step())
        assertEquals(listOf(Route.LAN), agent.routes)
        assertEquals(LaptopState.LIVE, repo.view().state)
        assertFalse(repo.view().snapshot.liveRemote)
        assertEquals(Route.LAN, agent.route)
    }

    @Test fun lanUnreachableFallsBackToTheAlternateAndRemembersIt() {
        paired()
        answers(Reply.Unreachable, ok)
        assertEquals(Poller.REMOTE_LIVE_MS, poller.step())
        assertEquals(listOf(Route.LAN, Route.REMOTE), agent.routes)
        assertTrue(repo.view().snapshot.liveRemote)
        assertEquals(Route.REMOTE, agent.route) // actions and the Laptop tab follow the answering address
        assertEquals(Route.REMOTE, poller.preferredRoute)
        agent.routes.clear()
        poller.step()
        assertEquals(listOf(Route.REMOTE), agent.routes) // tried first next time, LAN not asked
        assertEquals(1, rediscoveries) // LAN stopped answering on Wi-Fi: look for a new LAN address once
        assertEquals(Route.REMOTE, log.snapshot().lastRoute)
        assertEquals(ALT, log.snapshot().lastHost)
    }

    @Test fun onWifiTheLanAddressIsRetriedEveryMinuteWhileRemoteAnswers() {
        paired()
        answers(Reply.Unreachable, ok)
        poller.step()
        agent.routes.clear()
        clock.now += Poller.LAN_RETRY_MS
        answers(ok, ok)
        assertEquals(Poller.LIVE_MS, poller.step())
        assertEquals(listOf(Route.LAN), agent.routes)
        assertEquals(Route.LAN, poller.preferredRoute)
    }

    @Test fun aDifferentCertificateOnTheLanAddressAlsoFallsBack() {
        paired()
        answers(Reply.CertMismatch, ok) // another network reuses the laptop's home address
        poller.step()
        assertEquals(LaptopState.LIVE, repo.view().state)
        assertTrue(repo.view().snapshot.liveRemote)
    }

    @Test fun aRefusalIsFinalAndTheAlternateIsNotAsked() {
        paired()
        answers(Reply.Unauthorized, ok)
        assertEquals(Poller.REFUSED_MS, poller.step())
        assertEquals(listOf(Route.LAN), agent.routes)
        assertEquals(LaptopState.UNAUTHORIZED, repo.view().state)
    }

    @Test fun bothSilentIsOfflineNotCertChanged() {
        paired()
        answers(Reply.CertMismatch, Reply.Unreachable)
        assertEquals(Poller.BACKOFF_FIRST_MS, poller.step())
        assertEquals(LaptopState.OFFLINE, repo.view().state)
        assertEquals(Route.LAN, agent.route) // nothing answered: back to the preferred address
    }

    @Test fun offWifiWithAnAlternatePollsOnlyTheAlternate() {
        paired()
        conditions.onWifi = false
        answers(ok, ok)
        assertEquals(Poller.REMOTE_LIVE_MS, poller.step())
        assertEquals(listOf(Route.REMOTE), agent.routes)
        assertEquals(LaptopState.LIVE, repo.view().state)
        assertTrue(repo.view().snapshot.liveRemote)
    }

    @Test fun remoteWithoutInterestPollsGently() {
        paired()
        conditions.onWifi = false
        conditions.interested = false
        answers(ok, ok)
        assertEquals(Poller.REMOTE_IDLE_MS, poller.step())
        conditions.interested = true
        assertEquals(Poller.REMOTE_LIVE_MS, poller.step())
    }

    @Test fun offWifiWithoutAnAlternateKeepsTodaysOffWifiPause() {
        paired(alternate = null)
        conditions.onWifi = false
        assertEquals(Poller.PAUSED_MS, poller.step())
        assertEquals(0, agent.statsCalls)
        assertEquals(LaptopState.NO_WIFI, repo.view().state)
    }

    @Test fun screenOffStillPausesWithAnAlternate() {
        paired()
        conditions.onWifi = false
        conditions.screenOn = false
        assertEquals(Poller.PAUSED_MS, poller.step())
        assertEquals(0, agent.statsCalls)
    }

    @Test fun offWifiMissesBackOffButNeverRunMdns() {
        paired()
        conditions.onWifi = false
        answers(ok, Reply.Unreachable)
        val waits = List(6) { poller.step() }
        assertEquals(listOf(3_000L, 6_000L, 10_000L, 10_000L, 10_000L, 10_000L), waits)
        assertEquals(0, rediscoveries)
        assertEquals(LaptopState.OFFLINE, repo.view().state)
        assertTrue(agent.routes.all { it == Route.REMOTE })
    }

    @Test fun aNetworkChangeStartsFromLanAgain() {
        paired()
        answers(Reply.Unreachable, ok)
        poller.step()
        assertEquals(Route.REMOTE, poller.preferredRoute)
        poller.onNetworkChanged()
        agent.routes.clear()
        answers(ok, ok)
        poller.step()
        assertEquals(listOf(Route.LAN), agent.routes)
    }

    @Test fun helloIsReadOnTheFirstLivePollAndEveryTenMinutes() {
        paired(alternate = null)
        agent.helloReply = Hello(3, "L", Fixtures.FP, 1, alternates = listOf(ALT))
        poller.step()
        assertEquals(1, hellos.size)
        clock.now += Poller.HELLO_EVERY_MS - 1
        poller.step()
        assertEquals(1, hellos.size)
        clock.now += 1
        poller.step()
        assertEquals(2, hellos.size)
        assertEquals(listOf(ALT), hellos.last().alternates)
    }

    @Test fun rankingPrefersAnswersThenRefusalsThenSilenceThenOtherCertificates() {
        val ranked = listOf(ok, Reply.Locked, Reply.Unreachable, Reply.CertMismatch).map(Poller::rank)
        assertEquals(ranked.sortedDescending(), ranked)
        assertTrue(Poller.tryNext(Reply.Unreachable) && Poller.tryNext(Reply.CertMismatch) && Poller.tryNext(Reply.Failed(500)))
        assertFalse(Poller.tryNext(ok) || Poller.tryNext(Reply.Unauthorized) || Poller.tryNext(Reply.Locked))
        assertEquals(PollOutcome.OK, ok.toOutcome())
    }

    private companion object {
        const val ALT = "100.101.102.103"
    }
}
