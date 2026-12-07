package io.github.rajivk16.pocketwatch.service

import io.github.rajivk16.pocketwatch.data.ConnectionLog
import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.model.ActionInfo
import io.github.rajivk16.pocketwatch.model.Device
import io.github.rajivk16.pocketwatch.model.Hello
import io.github.rajivk16.pocketwatch.model.LaptopState
import io.github.rajivk16.pocketwatch.model.Route
import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.Run
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.net.ActionList
import io.github.rajivk16.pocketwatch.net.Agent
import io.github.rajivk16.pocketwatch.net.FakeClock
import io.github.rajivk16.pocketwatch.net.Fixtures
import io.github.rajivk16.pocketwatch.net.Reply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A scriptable [Agent]: [statsReplies] are served in order (the last one repeats), unless [byRoute] answers
 * for the route asked. Every route a `/stats` went to is recorded in [routes].
 */
class FakeAgent : Agent {
    var statsReplies: List<Reply<Stats>> = listOf(Reply.Ok(sample()))
    var byRoute: ((Route) -> Reply<Stats>)? = null
    var runReplies: ArrayDeque<Reply<Run?>> = ArrayDeque()
    var startReply: Reply<Run?> = Reply.Unreachable
    var helloReply: Hello? = null
    var statsCalls = 0
    var actionsCalls = 0
    var currentRunCalls = 0
    var helloCalls = 0
    val routes = ArrayList<Route>()
    override var route: Route = Route.LAN

    override fun stats(): Reply<Stats> {
        routes += route
        byRoute?.let {
            statsCalls++
            return it(route)
        }
        return statsReplies[minOf(statsCalls++, statsReplies.lastIndex)]
    }

    override fun hello(): Hello? {
        helloCalls++
        return helloReply
    }
    override fun actions(): Reply<ActionList> {
        actionsCalls++
        return Reply.Ok(ActionList(listOf(ActionInfo("build", "Build", "", "builtin", null, 1)), "{}"))
    }

    override fun startRun(actionId: String) = startReply
    override fun currentRun(): Reply<Run?> {
        currentRunCalls++
        return runReplies.removeFirstOrNull() ?: Reply.Unreachable
    }

    override fun cancelRun(): Reply<Run?> = Reply.Ok(run("cancelled"))
    override fun devices(): Reply<List<Device>> = Reply.Ok(emptyList())
    override fun forget(deviceId: String): Reply<Unit> = Reply.Ok(Unit)

    companion object {
        fun sample(cpu: Double = 12.0) = Stats(
            host = "L", cpu = cpu, ram = 40.0, ramUsedGb = 0.0, ramTotalGb = 0.0, disk = null, battery = null,
            plugged = null, uptimeS = 0, claudeTotal = 0, claudeActive = 0, topProc = "",
        )

        fun run(state: String) = Run("r1", "build", "Build", state, "", "")
    }
}

class PollerTest {
    private val clock = FakeClock()
    private val agent = FakeAgent()
    private val repo = LaptopRepository({ it() }, clock)
    private var rediscoveries = 0
    private val actionLists = ArrayList<ActionList>()

    private class Conditions(
        override var screenOn: Boolean = true,
        override var onWifi: Boolean = true,
        override var interested: Boolean = true,
    ) : Poller.Conditions

    private val conditions = Conditions()
    private val poller = Poller(agent, repo, conditions, clock, rediscover = { rediscoveries++ }, onActions = { actionLists += it })

    private fun paired() = repo.setPaired(Fixtures.laptop)

    @Test fun everyPollIsLoggedForDiagnostics() {
        val log = ConnectionLog()
        val logged = Poller(agent, repo, conditions, clock, rediscover = {}, onActions = {}, log = log)
        paired()
        agent.statsReplies = listOf(Reply.Ok(FakeAgent.sample().copy(latencyMs = 37)), Reply.Unreachable)
        logged.step()
        assertEquals(PollOutcome.OK, log.snapshot().lastOutcome)
        assertEquals(37L, log.snapshot().lastLatencyMs)
        logged.step()
        assertEquals(PollOutcome.UNREACHABLE, log.snapshot().lastOutcome)
        assertEquals(1, log.snapshot().misses)
        assertEquals(clock.nowMs(), log.snapshot().lastPollMs)
    }

    @Test fun pollsOnceASecondWhileLive() {
        paired()
        assertEquals(Poller.LIVE_MS, poller.step())
        assertEquals(Poller.LIVE_MS, poller.step())
        assertEquals(2, agent.statsCalls)
        assertEquals(LaptopState.LIVE, repo.view().state)
        assertEquals(2, repo.view().history.cpu.size)
    }

    @Test fun backsOffThreeThenSixThenTenSeconds() {
        paired()
        agent.statsReplies = listOf(Reply.Unreachable)
        val waits = List(6) { poller.step() }
        assertEquals(listOf(3_000L, 6_000L, 10_000L, 10_000L, 10_000L, 10_000L), waits)
        assertEquals(LaptopState.OFFLINE, repo.view().state)
    }

    @Test fun rediscoversAfterEveryThirdMissInARow() {
        paired()
        agent.statsReplies = listOf(Reply.Unreachable)
        repeat(2) { poller.step() }
        assertEquals(0, rediscoveries)
        poller.step()
        assertEquals(1, rediscoveries)
        repeat(3) { poller.step() }
        assertEquals(2, rediscoveries)
    }

    @Test fun aSuccessResetsTheMissCount() {
        paired()
        agent.statsReplies = listOf(Reply.Unreachable, Reply.Unreachable, Reply.Ok(FakeAgent.sample()), Reply.Unreachable)
        repeat(3) { poller.step() }
        assertEquals(0, poller.consecutiveMisses)
        assertEquals(Poller.BACKOFF_FIRST_MS, poller.step())
        assertEquals(0, rediscoveries)
    }

    @Test fun aDifferentCertificateAlsoTriggersRediscovery() {
        paired()
        agent.statsReplies = listOf(Reply.CertMismatch)
        repeat(3) { assertEquals(Poller.REFUSED_MS, poller.step()) }
        assertEquals(1, rediscoveries)
        assertEquals(LaptopState.CERT_CHANGED, repo.view().state)
    }

    @Test fun refusalsWaitLongAndDoNotRediscover() {
        paired()
        agent.statsReplies = listOf(Reply.Unauthorized)
        repeat(4) { assertEquals(Poller.REFUSED_MS, poller.step()) }
        assertEquals(0, rediscoveries)
        assertEquals(LaptopState.UNAUTHORIZED, repo.view().state)
        agent.statsReplies = listOf(Reply.Locked)
        agent.statsCalls = 0
        poller.step()
        assertEquals(LaptopState.LOCKED, repo.view().state)
    }

    @Test fun screenOffPausesWithoutPollingOrChangingState() {
        paired()
        poller.step()
        conditions.screenOn = false
        assertEquals(Poller.PAUSED_MS, poller.step())
        assertEquals(1, agent.statsCalls)
        assertEquals(LaptopState.LIVE, repo.view().state)
        conditions.screenOn = true
        assertEquals(Poller.LIVE_MS, poller.step())
        assertEquals(2, agent.statsCalls)
    }

    @Test fun offWifiStopsPollingAndSaysSo() {
        paired()
        conditions.onWifi = false
        assertEquals(Poller.PAUSED_MS, poller.step())
        assertEquals(0, agent.statsCalls)
        assertEquals(LaptopState.NO_WIFI, repo.view().state)
    }

    @Test fun unpairedNeverPolls() {
        assertEquals(Poller.UNPAIRED_MS, poller.step())
        assertEquals(0, agent.statsCalls)
        assertEquals(LaptopState.UNPAIRED, repo.view().state)
    }

    @Test fun aNetworkChangeResetsTheBackoff() {
        paired()
        agent.statsReplies = listOf(Reply.Unreachable)
        repeat(4) { poller.step() }
        poller.onNetworkChanged()
        assertEquals(Poller.BACKOFF_FIRST_MS, poller.step())
    }

    @Test fun refreshesActionsOnTheFirstLivePollAndEveryFiveMinutes() {
        paired()
        poller.step()
        assertEquals(1, agent.actionsCalls)
        assertEquals("build", actionLists.single().actions.single().id)
        clock.now += 60_000
        poller.step()
        assertEquals(1, agent.actionsCalls)
        clock.now += Poller.ACTIONS_EVERY_MS
        poller.step()
        assertEquals(2, agent.actionsCalls)
    }

    @Test fun freshPairingIsConnectingUntilTheFirstAnswer() {
        paired()
        assertEquals(LaptopState.CONNECTING, repo.view().state)
        agent.statsReplies = listOf(Reply.Unreachable)
        poller.step()
        assertEquals(LaptopState.OFFLINE, repo.view().state)
        assertTrue(repo.view().stats == null)
    }

    @Test fun runLoopsUntilToldToStopAndSleepsTheReturnedWaits() {
        paired()
        agent.statsReplies = listOf(Reply.Ok(FakeAgent.sample()), Reply.Unreachable)
        var steps = 0
        // keepGoing is asked before each step and before each sleep: 5 yeses = 3 steps, 2 sleeps
        poller.run(clock.sleeper) { steps++ < 5 }
        assertEquals(listOf(Poller.LIVE_MS, Poller.BACKOFF_FIRST_MS), clock.sleeps)
    }

    @Test fun backoffTable() {
        assertEquals(listOf(3_000L, 6_000L, 10_000L, 10_000L), (1..4).map(Poller::backoff))
        assertEquals(10_000L, Poller.backoff(1_000))
    }
}
