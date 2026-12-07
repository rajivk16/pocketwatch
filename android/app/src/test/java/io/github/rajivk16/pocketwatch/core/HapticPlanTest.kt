package io.github.rajivk16.pocketwatch.core

import io.github.rajivk16.pocketwatch.core.HapticPlan.Effect
import io.github.rajivk16.pocketwatch.core.HapticPlan.Feel
import io.github.rajivk16.pocketwatch.core.HapticPlan.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticPlanTest {
    private val all = HapticPlan.ALL_PRIMITIVES

    @Test fun arrivalIsASlowRiseThenAClickWhenTheMotorCanDoIt() {
        val e = HapticPlan.of(Feel.ARRIVAL, enabled = true, primitives = all, sdk = 36)
        assertEquals(
            Effect.Primitives(listOf(Step(HapticPlan.SLOW_RISE, 0.6f), Step(HapticPlan.CLICK, 1f, delayMs = 40))),
            e,
        )
    }

    @Test fun everyFeelHasPrimitivesOnAFullMotor() {
        Feel.entries.forEach { assertTrue(it.name, HapticPlan.of(it, true, all, 36) is Effect.Primitives) }
    }

    @Test fun withoutPrimitivesItFallsBackToTheSystemConstants() {
        assertEquals(Effect.Constant(HapticPlan.SEGMENT_TICK), HapticPlan.of(Feel.TICK, true, emptySet(), 34))
        assertEquals(Effect.Constant(HapticPlan.CLOCK_TICK), HapticPlan.of(Feel.TICK, true, emptySet(), 30))
        assertEquals(Effect.Constant(HapticPlan.CONFIRM), HapticPlan.of(Feel.CONFIRM, true, emptySet(), 30))
        assertEquals(Effect.Constant(HapticPlan.VIRTUAL_KEY), HapticPlan.of(Feel.CONFIRM, true, emptySet(), 29))
        assertEquals(Effect.Constant(HapticPlan.REJECT), HapticPlan.of(Feel.REJECT, true, emptySet(), 30))
        assertEquals(Effect.Constant(HapticPlan.LONG_PRESS), HapticPlan.of(Feel.REJECT, true, emptySet(), 26))
    }

    @Test fun aPartlyCapableMotorUsesTheFallbackRatherThanHalfAnEffect() {
        val noSlowRise = all - HapticPlan.SLOW_RISE
        assertEquals(Effect.Constant(HapticPlan.CONFIRM), HapticPlan.of(Feel.ARRIVAL, true, noSlowRise, 33))
    }

    @Test fun scrubTextureIsSilentOnOldPhones() {
        assertEquals(Effect.None, HapticPlan.of(Feel.TEXTURE_LOW, true, emptySet(), 26))
    }

    @Test fun offMeansNothing() {
        Feel.entries.forEach { assertEquals(Effect.None, HapticPlan.of(it, enabled = false, primitives = all, sdk = 36)) }
    }
}
