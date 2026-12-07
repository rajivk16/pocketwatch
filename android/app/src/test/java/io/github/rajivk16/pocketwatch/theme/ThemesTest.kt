package io.github.rajivk16.pocketwatch.theme

import io.github.rajivk16.pocketwatch.ui.state.Condition
import io.github.rajivk16.pocketwatch.ui.state.Headline
import io.github.rajivk16.pocketwatch.ui.state.Mood
import io.github.rajivk16.pocketwatch.ui.state.Pulses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ThemesTest {
    private fun lum(c: Int): Double {
        fun ch(v: Int): Double = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch((c shr 16) and 255) + 0.7152 * ch((c shr 8) and 255) + 0.0722 * ch(c and 255)
    }

    private fun ratio(a: Int, b: Int): Double {
        val (x, y) = listOf(lum(a), lum(b)).sortedDescending()
        return (x + 0.05) / (y + 0.05)
    }

    @Test fun everyGeneratedThemeHasEveryRoleInBothModesAndThreeContrasts() {
        val generated = ThemeId.entries.drop(1)
        assertEquals(generated.size, Schemes.SEEDS.size)
        for ((i, id) in generated.withIndex()) for (dark in listOf(false, true)) for (level in 0..2) {
            val p = Palette(Schemes.of(i, dark, level), dark)
            // M3: 4.5:1 for body text on its surfaces, more as the contrast level rises.
            val body = ratio(p[Role.ON_SURFACE], p[Role.SURFACE])
            assertTrue("$id dark=$dark level=$level body $body", body >= 4.5)
            assertTrue("$id on primary", ratio(p[Role.ON_PRIMARY], p[Role.PRIMARY]) >= 4.5)
            assertTrue("$id on primary container", ratio(p[Role.ON_PRIMARY_CONTAINER], p[Role.PRIMARY_CONTAINER]) >= 4.5)
            if (level == 2) assertTrue("$id high contrast body", body >= 7.0)
        }
    }

    @Test fun darkSurfacesAreDarkerThanLight() {
        for (i in Schemes.SEEDS.indices) {
            assertTrue(lum(Schemes.of(i, true, 0)[Role.SURFACE.ordinal]) < lum(Schemes.of(i, false, 0)[Role.SURFACE.ordinal]))
        }
    }

    @Test fun graphiteIsSharpAndOrchidIsRound() {
        assertEquals(0f, ThemeId.GRAPHITE.rond)
        assertEquals(100f, ThemeId.ORCHID.rond)
        assertEquals(Silhouette.SQUARE, ThemeId.GRAPHITE.signature)
    }

    @Test fun aLookFollowsTheSystemUnlessItSaysOtherwise() {
        assertTrue(Look().dark(systemDark = true))
        assertTrue(Look(appearance = Appearance.DARK).dark(systemDark = false))
        assertEquals(false, Look(appearance = Appearance.LIGHT).dark(systemDark = true))
    }
}

class PulsesTest {
    private fun c(h: Headline, cpu: Int? = 40, mood: Mood = Mood.CALM) = Condition(h, mood, cpu, 50, null, null, 0)

    @Test fun livePulsesKeepOneShapeAndOnlyConnectingLoads() {
        for (h in Headline.entries) {
            val look = Pulses.of(c(h))
            when {
                h == Headline.CONNECTING -> assertNull(look.silhouette)
                c(h).live -> assertEquals("$h", Pulses.LIVE, look.silhouette)
                else -> assertEquals("$h", Pulses.RESTING, look.silhouette)
            }
        }
    }

    @Test fun theMoodPaintsThePulseAndOnlyLiveVerdictsTurn() {
        val hot = Pulses.of(c(Headline.FLAT_OUT, cpu = 97, mood = Mood.ALERT))
        assertEquals(Role.ERROR_CONTAINER, hot.container)
        assertEquals(Role.ON_ERROR_CONTAINER, hot.content)
        assertEquals(Role.ERROR, hot.ring)
        assertEquals(0.97f, hot.load!!, 0.001f)
        assertEquals(Role.PRIMARY_CONTAINER, Pulses.of(c(Headline.COOL)).container)
        assertNotNull(Pulses.of(c(Headline.COOL)).turnMs)
        assertNull(Pulses.of(c(Headline.ASLEEP)).turnMs)
        assertNull(Pulses.of(c(Headline.ASLEEP)).load)
    }

    @Test fun busierTurnsFaster() {
        assertEquals(Pulses.SLOWEST_TURN_MS, Pulses.turn(0))
        assertEquals(Pulses.FASTEST_TURN_MS, Pulses.turn(100))
        assertTrue(Pulses.turn(60) < Pulses.turn(20))
        assertEquals(Pulses.FASTEST_TURN_MS, Pulses.turn(250))
    }
}
