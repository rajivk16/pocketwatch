package io.github.rajivk16.pocketwatch

import io.github.rajivk16.pocketwatch.net.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionArmTest {
    private val clock = FakeClock()
    private val arm = ActionArm(clock)

    @Test fun firstTapArmsSecondTapFires() {
        assertFalse(arm.tap("build"))
        assertEquals("build", arm.armed())
        assertTrue(arm.tap("build"))
        assertNull(arm.armed())
    }

    @Test fun armingExpires() {
        arm.tap("build")
        clock.now += ActionArm.ARM_MS
        assertNull(arm.armed())
        assertFalse(arm.tap("build")) // re-arms instead of firing
    }

    @Test fun tappingAnotherActionMovesTheArm() {
        arm.tap("build")
        assertFalse(arm.tap("review"))
        assertEquals("review", arm.armed())
        assertFalse(arm.tap("build"))
    }
}
