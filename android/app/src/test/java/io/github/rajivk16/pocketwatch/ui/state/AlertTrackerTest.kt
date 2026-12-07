package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.data.AlertKind
import io.github.rajivk16.pocketwatch.model.Stats
import io.github.rajivk16.pocketwatch.ui.state.AlertTracker.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertTrackerTest {
    private val base = Stats(
        host = "x", cpu = 10.0, ram = 40.0, ramUsedGb = 6.0, ramTotalGb = 16.0, disk = 50.0, battery = 80,
        plugged = true, uptimeS = 1, claudeTotal = 0, claudeActive = 0, topProc = "code", cpuTempC = 60.0,
        top = listOf(Stats.Proc("chrome", 40.0, 900)),
    )
    private val t = AlertTracker()

    private fun claude(vararg s: Stats.ClaudeSession) = base.copy(claude = s.toList())

    @Test fun hotFiresOnceUntilItCoolsBelowEighty() {
        assertEquals(listOf(Event.Hot(90, "chrome")), t.update(base.copy(cpuTempC = 90.0), live = true, nowMs = 0))
        assertEquals(emptyList<Event>(), t.update(base.copy(cpuTempC = 92.0), true, 1_000))
        assertEquals(emptyList<Event>(), t.update(base.copy(cpuTempC = 82.0), true, 2_000)) // still warm: no re-arm
        assertEquals(emptyList<Event>(), t.update(base.copy(cpuTempC = 88.0), true, 3_000))
        t.update(base.copy(cpuTempC = 70.0), true, 4_000)
        assertEquals(listOf(Event.Hot(86, "chrome")), t.update(base.copy(cpuTempC = 86.0), true, 5_000))
    }

    @Test fun batteryLowOnlyUnpluggedAndClearsWhenPlugged() {
        assertEquals(emptyList<Event>(), t.update(base.copy(battery = 10, plugged = true), true, 0))
        assertEquals(listOf(Event.BatteryLow(10)), t.update(base.copy(battery = 10, plugged = false), true, 1))
        assertEquals(emptyList<Event>(), t.update(base.copy(battery = 9, plugged = false), true, 2))
        t.update(base.copy(battery = 9, plugged = true), true, 3)
        assertEquals(listOf(Event.BatteryLow(9)), t.update(base.copy(battery = 9, plugged = false), true, 4))
    }

    @Test fun claudeFinishedAfterAMinuteIdle() {
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 0)
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 120_000)
        assertEquals(emptyList<Event>(), t.update(claude(Stats.ClaudeSession("api", false, 25)), true, 140_000))
        assertEquals(listOf(Event.ClaudeFinished("api", 2)), t.update(claude(Stats.ClaudeSession("api", false, 61)), true, 176_000))
        assertEquals(emptyList<Event>(), t.update(claude(Stats.ClaudeSession("api", false, 90)), true, 205_000))
    }

    @Test fun aSessionThatResumesIsNotFinished() {
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 0)
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 60_000)
        assertEquals(emptyList<Event>(), t.update(claude(Stats.ClaudeSession("api", false, 30)), true, 90_000))
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 100_000)
        assertEquals(emptyList<Event>(), t.update(claude(Stats.ClaudeSession("api", false, 15)), true, 110_000))
    }

    @Test fun aBriefSessionIsNotAnnounced() {
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 0)
        assertEquals(emptyList<Event>(), t.update(claude(Stats.ClaudeSession("api", false, 70)), true, 10_000))
    }

    @Test fun offlineAfterTwoMinutesAndOnlyOnce() {
        t.update(base, live = true, nowMs = 0)
        assertEquals(emptyList<Event>(), t.update(null, live = false, nowMs = 60_000))
        assertEquals(listOf(Event.Offline(2)), t.update(null, false, 121_000))
        assertEquals(emptyList<Event>(), t.update(null, false, 400_000))
        t.update(base, true, 401_000)
        t.update(null, false, 402_000)
        assertEquals(listOf(Event.Offline(2)), t.update(null, false, 523_000))
    }

    @Test fun workingTimeIsTheLongestSessionStillWorking() {
        assertNull(t.workingMs())
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 0)
        t.update(claude(Stats.ClaudeSession("api", true, 1), Stats.ClaudeSession("web", true, 1)), true, 60_000)
        assertEquals(60_000L, t.workingMs())
        t.update(claude(Stats.ClaudeSession("api", false, 30), Stats.ClaudeSession("web", true, 1)), true, 400_000)
        assertEquals(340_000L, t.workingMs()) // api went quiet; web has worked since 60 s
    }

    @Test fun noWorkingTimeOnceAllAreQuietOrTheLaptopIsGone() {
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 0)
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 90_000)
        t.update(claude(Stats.ClaudeSession("api", false, 25)), true, 100_000)
        assertNull(t.workingMs())
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 110_000)
        t.update(null, false, 120_000)
        assertNull(t.workingMs())
    }

    @Test fun eachEventAnswersToItsOwnSwitch() {
        assertEquals(AlertKind.RUNNING_HOT, AlertTracker.kindOf(Event.Hot(90, null)))
        assertEquals(AlertKind.BATTERY_LOW, AlertTracker.kindOf(Event.BatteryLow(9)))
        assertEquals(AlertKind.CLAUDE_FINISHED, AlertTracker.kindOf(Event.ClaudeFinished("api", 3)))
        assertEquals(AlertKind.OFFLINE, AlertTracker.kindOf(Event.Offline(2)))
    }

    @Test fun afterAPauseTheOfflineClockStartsAgain() {
        t.update(base, true, 0)
        t.resumed(3_600_000) // the phone slept for an hour: no reading was missed, none was taken
        assertEquals(emptyList<Event>(), t.update(null, false, 3_660_000))
        assertEquals(listOf(Event.Offline(2)), t.update(null, false, 3_720_000))
    }

    @Test fun aPauseDoesNotStretchAWorkingSession() {
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 0)
        t.update(claude(Stats.ClaudeSession("api", true, 1)), true, 120_000)
        t.resumed(3_600_000)
        assertEquals(listOf(Event.ClaudeFinished("api", 2)), t.update(claude(Stats.ClaudeSession("api", false, 900)), true, 3_601_000))
    }

    @Test fun neverOfflineBeforeEverBeingLive() = assertEquals(emptyList<Event>(), t.update(null, false, 999_999))

    @Test fun staleReadingsRaiseNothing() =
        assertEquals(emptyList<Event>(), t.update(base.copy(cpuTempC = 99.0, battery = 1, plugged = false), live = false, nowMs = 0))
}
