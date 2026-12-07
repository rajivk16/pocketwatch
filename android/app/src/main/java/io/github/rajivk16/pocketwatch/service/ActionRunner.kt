package io.github.rajivk16.pocketwatch.service

import io.github.rajivk16.pocketwatch.core.Clock
import io.github.rajivk16.pocketwatch.core.Sleeper
import io.github.rajivk16.pocketwatch.data.LaptopRepository
import io.github.rajivk16.pocketwatch.model.Run
import io.github.rajivk16.pocketwatch.net.Agent
import io.github.rajivk16.pocketwatch.net.Reply
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Starts an action on the laptop and follows it to the end, publishing each state of the run to the
 * [repository] so widgets and screens show progress. Pure Kotlin; blocking; one run at a time.
 */
class ActionRunner(
    private val agent: Agent,
    private val repository: LaptopRepository,
    private val clock: Clock,
    private val sleeper: Sleeper,
) {
    private val busy = AtomicBoolean(false)

    /**
     * Starts [actionId] and follows it until it ends, [MAX_FOLLOW_MS] pass, or [MAX_MISSES] polls in a row
     * fail. If another run is already going on the laptop (409), that run is followed instead. Returns the
     * last known run; null when nothing started. A call while another is in progress returns null at once.
     */
    fun run(actionId: String): Run? {
        if (!busy.compareAndSet(false, true)) return null
        try {
            val started = agent.startRun(actionId)
            val first = when {
                started is Reply.Ok -> started.value
                started is Reply.Failed && started.status == HTTP_CONFLICT -> agent.currentRun().valueOrNull()
                else -> null
            } ?: return null
            repository.setRun(first)
            return follow(first)
        } finally {
            busy.set(false)
        }
    }

    /** Asks the laptop to cancel the current run and publishes what it says. Blocking. */
    fun cancel(): Run? = agent.cancelRun().valueOrNull()?.also(repository::setRun)

    /** Fetches the current run once (e.g. when a screen opens) and publishes it. Blocking. */
    fun refresh(): Run? = agent.currentRun().valueOrNull()?.also(repository::setRun)

    private fun follow(first: Run): Run {
        var run = first
        var misses = 0
        val deadline = clock.elapsedMs() + MAX_FOLLOW_MS
        while (run.running && misses < MAX_MISSES && clock.elapsedMs() < deadline) {
            sleeper.sleep(FOLLOW_MS)
            val next = agent.currentRun()
            val value = next.valueOrNull()
            if (next is Reply.Ok && value != null) {
                misses = 0
                run = value
                repository.setRun(run)
            } else {
                misses++
            }
        }
        return run
    }

    companion object {
        /** How often a running action is checked. */
        const val FOLLOW_MS = 1_500L

        /** Polls in a row that may fail before we stop following (the widget keeps the last state). */
        const val MAX_MISSES = 10

        /** Longest an action may run (the agent caps them at 60 minutes) plus a margin. */
        const val MAX_FOLLOW_MS = 65 * 60_000L

        private const val HTTP_CONFLICT = 409
    }
}
