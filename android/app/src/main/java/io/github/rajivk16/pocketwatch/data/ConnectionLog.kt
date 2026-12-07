package io.github.rajivk16.pocketwatch.data

import io.github.rajivk16.pocketwatch.model.PollOutcome
import io.github.rajivk16.pocketwatch.model.Route

/** What the last rediscovery of the paired laptop found. */
data class RefindNote(
    /** Phone wall-clock time the search ended. */
    val atMs: Long,
    /** Where the laptop answered, or null if it was not found in the window. */
    val foundAt: String?,
)

/** A copy of [ConnectionLog] at one moment, for the diagnostics block. */
data class LinkSnapshot(
    /** Phone wall-clock time of the last poll, or null if none since the app started. */
    val lastPollMs: Long? = null,
    /** How the last poll ended. */
    val lastOutcome: PollOutcome? = null,
    /** Round trip of the last successful poll. */
    val lastLatencyMs: Long? = null,
    /** Polls in a row without a usable answer. */
    val misses: Int = 0,
    /** Which address gave the last successful answer, and its host, or null before the first. */
    val lastRoute: Route? = null,
    val lastHost: String? = null,
    /** The last rediscovery, if any ran. */
    val refind: RefindNote? = null,
    /** True while a rediscovery is listening. */
    val refinding: Boolean = false,
)

/**
 * A small, thread-safe record of how the connection is doing, written by the poll loop and the rediscovery and
 * read by the Laptop screen's diagnostics. Holds no secrets (no token, no code). Pure Kotlin.
 */
class ConnectionLog {
    private var snap = LinkSnapshot()

    /**
     * One poll ended with [outcome] at [nowMs]; [latencyMs] is the round trip when it succeeded, through [route]
     * at [host] (both kept only for a success, so the diagnostics say where the last answer came from).
     */
    @Synchronized
    fun poll(outcome: PollOutcome, nowMs: Long, latencyMs: Long?, route: Route = Route.LAN, host: String? = null) {
        val ok = outcome == PollOutcome.OK
        snap = snap.copy(
            lastPollMs = nowMs,
            lastOutcome = outcome,
            lastLatencyMs = if (ok) latencyMs else snap.lastLatencyMs,
            misses = if (ok) 0 else snap.misses + 1,
            lastRoute = if (ok) route else snap.lastRoute,
            lastHost = if (ok) host else snap.lastHost,
        )
    }

    /** A rediscovery started listening. */
    @Synchronized
    fun refindStarted() {
        snap = snap.copy(refinding = true)
    }

    /** A rediscovery ended at [nowMs]: found at [host]:[port], or not found (null host). */
    @Synchronized
    fun refindEnded(nowMs: Long, host: String?, port: Int = 0) {
        snap = snap.copy(refinding = false, refind = RefindNote(nowMs, host?.let { "$it:$port" }))
    }

    /** The current record. */
    @Synchronized
    fun snapshot(): LinkSnapshot = snap

    /** Forgets everything (a new pairing). */
    @Synchronized
    fun reset() {
        snap = LinkSnapshot()
    }
}
