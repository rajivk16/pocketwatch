package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.AlertKind
import io.github.rajivk16.pocketwatch.model.Stats
import kotlin.math.roundToInt

/**
 * Turns live readings into alert events, each fired once per episode (design decision, docs/DESIGN.md
 * "Alerts"). Pure: the live loop feeds it every poll; `service/Alerts.kt` turns events into notifications for the
 * kinds the owner switched on.
 *
 * - Running hot: CPU at or above 85 °C; re-arms only once it has cooled below 80 °C.
 * - Battery low: 15 % or less while unplugged; re-arms when plugged in or back above 20 %.
 * - Claude finished: a session that worked for at least 30 s and has now been idle for 60 s. The agent calls a
 *   session working while its transcript changed in the last 20 s, so a long build can look idle for a while;
 *   the minute of quiet keeps that from announcing a finish that did not happen.
 * - Offline: no answer for 2 minutes after having been live; re-arms when it answers again.
 * Readings that are not live (stale or missing) raise nothing but the offline event.
 */
class AlertTracker {
    sealed interface Event {
        data class Hot(val tempC: Int, val cause: String?) : Event
        data class BatteryLow(val percent: Int) : Event
        data class ClaudeFinished(val project: String, val minutes: Int) : Event
        data class Offline(val minutes: Int) : Event
    }

    private var hotFired = false
    private var batteryFired = false
    private var offlineFired = false
    private var lastLiveMs: Long? = null
    private val workingSince = mutableMapOf<String, Long>()  // project -> first poll seen working
    private val lastWorkingMs = mutableMapOf<String, Long>()  // project -> last poll seen working
    private var workingNow = emptySet<String>()  // projects working at the last live poll
    private var lastUpdateMs = 0L

    /**
     * How long the longest session that is working right now has been at it (for the "Claude · working 6 min"
     * line of the live notification), or null when none is, or the laptop is not live.
     */
    fun workingMs(): Long? = workingNow.mapNotNull { workingSince[it] }.minOrNull()?.let { lastUpdateMs - it }

    /**
     * Polling was paused (screen off, phone off Wi-Fi) and starts again at [nowMs]: nothing was learned in between,
     * so the two minutes before an offline alert count from now, not from the last reading before the pause.
     */
    fun resumed(nowMs: Long) {
        if (lastLiveMs != null) lastLiveMs = nowMs
        workingNow = emptySet()
    }

    fun update(s: Stats?, live: Boolean, nowMs: Long): List<Event> {
        val out = mutableListOf<Event>()
        if (!live || s == null) {
            workingNow = emptySet()
            val since = lastLiveMs
            if (since != null && !offlineFired && nowMs - since >= OFFLINE_MS) {
                offlineFired = true
                out += Event.Offline(((nowMs - since) / MINUTE_MS).toInt())
            }
            return out
        }
        lastLiveMs = nowMs
        lastUpdateMs = nowMs
        offlineFired = false

        val temp = s.cpuTempC ?: s.sensors?.cpuTempC
        if (temp != null) {
            if (!hotFired && temp >= HOT_C) {
                hotFired = true
                out += Event.Hot(temp.roundToInt(), s.top.firstOrNull()?.name)
            } else if (hotFired && temp < COOL_C) {
                hotFired = false
            }
        }

        val battery = s.battery
        if (battery != null) {
            if (!batteryFired && battery <= BATTERY_LOW && s.plugged == false) {
                batteryFired = true
                out += Event.BatteryLow(battery)
            } else if (batteryFired && (s.plugged == true || battery > BATTERY_REARM)) {
                batteryFired = false
            }
        }

        val seen = s.claude.associateBy { it.project }
        for ((project, session) in seen) {
            if (session.working) {
                workingSince.putIfAbsent(project, nowMs)
                lastWorkingMs[project] = nowMs
            }
        }
        workingNow = seen.values.filter { it.working }.mapTo(mutableSetOf()) { it.project }
        for (project in workingSince.keys.toList()) {
            val session = seen[project]
            if (session != null && session.working) continue
            val start = workingSince.getValue(project)
            val worked = lastWorkingMs.getValue(project) - start
            if (session == null || session.idleS >= IDLE_S) {
                workingSince.remove(project)
                lastWorkingMs.remove(project)
                if (worked >= MIN_WORK_MS) out += Event.ClaudeFinished(project, (worked / MINUTE_MS).toInt().coerceAtLeast(1))
            }
        }
        return out
    }

    companion object {
        /** The owner's switch that governs [e]. */
        fun kindOf(e: Event): AlertKind = when (e) {
            is Event.Hot -> AlertKind.RUNNING_HOT
            is Event.BatteryLow -> AlertKind.BATTERY_LOW
            is Event.ClaudeFinished -> AlertKind.CLAUDE_FINISHED
            is Event.Offline -> AlertKind.OFFLINE
        }

        const val HOT_C = 85.0
        const val COOL_C = 80.0
        const val BATTERY_LOW = 15
        const val BATTERY_REARM = 20
        const val IDLE_S = 60L
        const val MIN_WORK_MS = 30_000L
        const val OFFLINE_MS = 120_000L
        private const val MINUTE_MS = 60_000L
    }
}
