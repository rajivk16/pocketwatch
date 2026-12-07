package io.github.rajivk16.pocketwatch.service

import io.github.rajivk16.pocketwatch.core.Clock
import io.github.rajivk16.pocketwatch.core.Sleeper
import io.github.rajivk16.pocketwatch.data.ConnectionLog
import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.model.Environment
import io.github.rajivk16.pocketwatch.model.Hello
import io.github.rajivk16.pocketwatch.model.PairedLaptop
import io.github.rajivk16.pocketwatch.model.Route
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.net.ActionList
import io.github.rajivk16.pocketwatch.net.Agent
import io.github.rajivk16.pocketwatch.net.Reply

/**
 * The poll loop's brain, free of Android so it is unit-tested with a fake [Agent] and [Clock].
 *
 * Each [step] checks the [conditions], polls `/stats` when it should, records the result in [repository],
 * and returns how long to wait before the next step (see docs/ARCHITECTURE.md, "Poll policy"):
 * - two addresses ([Route]): on Wi-Fi the LAN address first, then the alternate (Tailscale) one if the LAN
 *   one does not answer; off Wi-Fi only the alternate. The address that answered is tried first next time
 *   (a network change starts again from LAN, and on Wi-Fi LAN is retried every [LAN_RETRY_MS]);
 * - 1 s while live on the LAN; through the alternate [REMOTE_LIVE_MS] while a screen holds interest, else
 *   [REMOTE_IDLE_MS]; 3 s, 6 s, then 10 s while unreachable; 10 s when refused, locked, or the certificate
 *   differs;
 * - [rediscover] (mDNS, so only on Wi-Fi) after every [REDISCOVER_AFTER] consecutive misses (unreachable or a
 *   different certificate: the laptop may have a new IP and something else the old one), and when on Wi-Fi only
 *   the alternate answered;
 * - no polling with the screen off, nor off Wi-Fi without an alternate address (long waits, cut short by a wake);
 * - actions refreshed through [onActions] on the first live poll and every [ACTIONS_EVERY_MS] after; `/hello`
 *   handed to [onHello] (which learns the alternate address) on the first live poll and every [HELLO_EVERY_MS].
 *
 * Threading: [step] and [run] belong to one poll thread; [onNetworkChanged] may be called from any thread.
 */
class Poller(
    private val agent: Agent,
    private val repository: LaptopRepository,
    private val conditions: Conditions,
    private val clock: Clock,
    private val rediscover: () -> Unit,
    private val onActions: (ActionList) -> Unit,
    private val log: ConnectionLog = ConnectionLog(),
    private val onHello: (Hello) -> Unit = {},
) {
    /** What the phone is doing right now; read on every step. */
    interface Conditions {
        /** The screen is on (interactive). */
        val screenOn: Boolean

        /** The default network is Wi-Fi. */
        val onWifi: Boolean

        /** A screen of the app is visible (it holds the repository's interest): poll the remote address briskly. */
        val interested: Boolean
    }

    private var misses = 0
    private var actionsAt: Long? = null
    private var helloAt: Long? = null
    private var preferred = Route.LAN
    private var lanTriedAt: Long? = null
    @Volatile private var networkChanged = false

    /** Consecutive polls without a usable answer, for tests and diagnostics. */
    val consecutiveMisses: Int get() = misses

    /** The address tried first on the next step. */
    val preferredRoute: Route get() = preferred

    /** The network changed: forget the backoff (and the remembered address) so the next step polls at once. Any thread. */
    fun onNetworkChanged() {
        networkChanged = true
    }

    /** Runs one step and returns the milliseconds to wait before the next. */
    fun step(): Long {
        if (networkChanged) {
            networkChanged = false
            misses = 0
            preferred = Route.LAN
        }
        val laptop = repository.pairedLaptop
        val hasAlternate = laptop?.alternate != null
        val env = Environment(paired = laptop != null, onWifi = conditions.onWifi, remote = hasAlternate)
        if (laptop == null) {
            repository.applyPoll(env, null)
            actionsAt = null
            helloAt = null
            return UNPAIRED_MS
        }
        if (!conditions.screenOn) return PAUSED_MS
        if (!env.onWifi && !hasAlternate) {
            repository.applyPoll(env, null)
            misses = 0
            return PAUSED_MS
        }
        val (route, reply) = poll(routes(env.onWifi, hasAlternate))
        val outcome = reply.toOutcome()
        repository.applyPoll(env, outcome, reply.valueOrNull(), route)
        log.poll(outcome, clock.nowMs(), reply.valueOrNull()?.latencyMs, route, hostOf(laptop, route))
        return when (reply) {
            is Reply.Ok -> {
                misses = 0
                refreshIfDue()
                if (route == Route.LAN) LIVE_MS else if (conditions.interested) REMOTE_LIVE_MS else REMOTE_IDLE_MS
            }
            Reply.CertMismatch -> {
                miss(env.onWifi)
                REFUSED_MS
            }
            Reply.Unauthorized, Reply.Locked -> REFUSED_MS
            Reply.Unreachable, Reply.Unpaired, is Reply.Failed -> backoff(miss(env.onWifi))
        }
    }

    /** Steps until [keepGoing] is false, sleeping on [sleeper] in between. */
    fun run(sleeper: Sleeper, keepGoing: () -> Boolean) {
        while (keepGoing()) {
            val wait = step()
            if (keepGoing()) sleeper.sleep(wait)
        }
    }

    /** The addresses to try this step, in order. */
    private fun routes(onWifi: Boolean, hasAlternate: Boolean): List<Route> = when {
        !onWifi -> listOf(Route.REMOTE)
        !hasAlternate -> listOf(Route.LAN)
        preferred == Route.REMOTE && !lanRetryDue() -> listOf(Route.REMOTE, Route.LAN)
        else -> listOf(Route.LAN, Route.REMOTE)
    }

    private fun lanRetryDue(): Boolean {
        val last = lanTriedAt ?: return true
        return clock.elapsedMs() - last >= LAN_RETRY_MS
    }

    /**
     * Asks each route in [order] until one gives a definite answer (OK, refused, locked); returns the most
     * useful reply ([rank]) and its route. The answering route becomes the [preferred] one and the [agent]'s.
     */
    private fun poll(order: List<Route>): Pair<Route, Reply<Stats>> {
        var best: Pair<Route, Reply<Stats>>? = null
        for (r in order) {
            if (r == Route.LAN) lanTriedAt = clock.elapsedMs()
            agent.route = r
            val reply = agent.stats()
            if (best == null || rank(reply) > rank(best.second)) best = r to reply
            if (!tryNext(reply)) break
        }
        val (route, reply) = requireNotNull(best)
        if (reply is Reply.Ok) {
            // On Wi-Fi the LAN address just stopped answering while the alternate works: the laptop may have a new
            // LAN address. Look once (not on every periodic LAN retry).
            if (route == Route.REMOTE && preferred == Route.LAN && conditions.onWifi) rediscover()
            preferred = route
        }
        agent.route = if (reply is Reply.Ok) route else order.first()
        return route to reply
    }

    private fun hostOf(laptop: PairedLaptop, route: Route): String? =
        if (route == Route.LAN) laptop.host else laptop.alternate

    private fun miss(onWifi: Boolean): Int {
        misses++
        if (onWifi && misses % REDISCOVER_AFTER == 0) rediscover()
        return misses
    }

    private fun refreshIfDue() {
        val now = clock.elapsedMs()
        if (due(actionsAt, ACTIONS_EVERY_MS, now)) {
            actionsAt = now
            agent.actions().valueOrNull()?.let(onActions)
        }
        if (due(helloAt, HELLO_EVERY_MS, now)) {
            helloAt = now
            agent.hello()?.let(onHello)
        }
    }

    private fun due(last: Long?, every: Long, now: Long) = last == null || now - last >= every

    companion object {
        /** Poll interval while live on the LAN. */
        const val LIVE_MS = 1_000L

        /** Poll interval while live through the alternate address with an app screen visible. */
        const val REMOTE_LIVE_MS = 2_000L

        /** Poll interval while live through the alternate address with only widgets placed (mobile data). */
        const val REMOTE_IDLE_MS = 15_000L

        /** First wait after a miss; doubles up to [BACKOFF_MAX_MS]. */
        const val BACKOFF_FIRST_MS = 3_000L

        /** Longest wait while unreachable. */
        const val BACKOFF_MAX_MS = 10_000L

        /** Wait after a refusal (401, 429, other certificate): asking faster changes nothing. */
        const val REFUSED_MS = 10_000L

        /** Wait while paused (screen off, off Wi-Fi); a wake ends it early. */
        const val PAUSED_MS = 60_000L

        /** Wait while not paired; pairing wakes the loop. */
        const val UNPAIRED_MS = 30_000L

        /** Misses in a row that trigger a rediscovery. */
        const val REDISCOVER_AFTER = 3

        /** How often the action list is refreshed while live. */
        const val ACTIONS_EVERY_MS = 5 * 60_000L

        /** How often `/hello` is read while live (it may name a new alternate address). */
        const val HELLO_EVERY_MS = 10 * 60_000L

        /** On Wi-Fi while the alternate answers, how often the LAN address is tried first again. */
        const val LAN_RETRY_MS = 60_000L

        /** The wait after the [misses]-th consecutive miss: 3 s, 6 s, then 10 s. */
        fun backoff(misses: Int): Long {
            var wait = BACKOFF_FIRST_MS
            repeat((misses - 1).coerceIn(0, MAX_DOUBLINGS)) { wait *= 2 }
            return wait.coerceAtMost(BACKOFF_MAX_MS)
        }

        /** How useful a reply is when two routes disagree: an answer beats a refusal beats silence beats another certificate. */
        fun rank(reply: Reply<*>): Int = when (reply) {
            is Reply.Ok -> RANK_OK
            Reply.Unauthorized, Reply.Locked -> RANK_REFUSED
            Reply.Unreachable, Reply.Unpaired, is Reply.Failed -> RANK_SILENT
            Reply.CertMismatch -> RANK_OTHER_CERT
        }

        /** True when [reply] says nothing about the laptop itself, so the other address is worth a try. */
        fun tryNext(reply: Reply<*>): Boolean = rank(reply) <= RANK_SILENT

        private const val MAX_DOUBLINGS = 8
        private const val RANK_OK = 3
        private const val RANK_REFUSED = 2
        private const val RANK_SILENT = 1
        private const val RANK_OTHER_CERT = 0
    }
}
