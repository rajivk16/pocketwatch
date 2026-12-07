package io.github.rajivk16.pocketwatch.core

import org.junit.Assert.assertTrue
import org.junit.Test

class WakeableSleeperTest {
    @Test fun wakeCutsASleepShort() {
        val s = WakeableSleeper()
        val t = Thread { Thread.sleep(50); s.wake() }
        val t0 = System.nanoTime()
        t.start()
        s.sleep(10_000)
        t.join()
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 5_000)
    }

    @Test fun anEarlierWakeIsRemembered() {
        val s = WakeableSleeper()
        s.wake()
        val t0 = System.nanoTime()
        s.sleep(10_000)
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 5_000)
    }

    @Test fun aRememberedWakeIsUsedOnce() {
        val s = WakeableSleeper()
        s.wake()
        s.sleep(10_000)
        val t0 = System.nanoTime()
        s.sleep(30)
        assertTrue((System.nanoTime() - t0) / 1_000_000 >= 25)
    }
}
