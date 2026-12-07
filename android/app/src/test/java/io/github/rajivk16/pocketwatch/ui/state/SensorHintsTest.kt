package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SensorHintsTest {
    @Test fun aMissingSensorGetsAdviceForThatLaptopsSystem() {
        assertEquals(R.string.sensors_hint_needs_windows, SensorHints.of(SensorState.NEEDS_HELPER, "Windows 11 (10.0.26300)"))
        assertEquals(R.string.sensors_hint_needs_macos, SensorHints.of(SensorState.NEEDS_HELPER, "Darwin 25.1.0 (Darwin Kernel)"))
        assertEquals(R.string.sensors_hint_needs_linux, SensorHints.of(SensorState.NEEDS_HELPER, "Linux 6.8.0-49-generic (#49)"))
    }

    @Test fun anUnknownSystemGetsTheGeneralAdvice() {
        assertEquals(R.string.sensors_hint_needs_other, SensorHints.of(SensorState.NEEDS_HELPER, null))
        assertEquals(R.string.sensors_hint_needs_other, SensorHints.of(SensorState.NEEDS_HELPER, "FreeBSD 14"))
    }

    @Test fun hwinfoAdviceIsOnlyEverForWindowsStates() {
        assertEquals(R.string.sensors_hint_hwinfo_stopped, SensorHints.of(SensorState.HWINFO_STOPPED, "Windows 11"))
        assertEquals(R.string.sensors_hint_old_agent, SensorHints.of(SensorState.OLD_AGENT, "Linux 6.8"))
    }

    @Test fun workingSensorsNeedNoHint() {
        assertNull(SensorHints.of(SensorState.AGENT, "Linux 6.8"))
        assertNull(SensorHints.of(SensorState.HWINFO, "Windows 11"))
    }
}
