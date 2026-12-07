package io.github.rajivk16.pocketwatch.core

/**
 * Which vibration a moment gets on this phone. Pure: the Android side (`ui/parts/Haptics.kt`) asks once which
 * composition primitives the motor supports and plays what this returns.
 *
 * The vocabulary is small on purpose (design decision, docs/DESIGN.md "Haptics"): every feel answers something
 * the person did or is waiting for, never decoration. A rich motor gets composed primitives; any other phone
 * gets the closest system constant (which also honours the system haptics setting); off means nothing at all.
 * A motor that supports only some of a feel's primitives gets the fallback, never half an effect.
 */
object HapticPlan {
    enum class Feel {
        /** A selection moved: tab, segment, chip. */
        TICK,
        /** Something the person asked for started: an action ran, a phone was approved. */
        CONFIRM,
        /** It did not happen: a run failed, pairing was denied. */
        REJECT,
        /** A gesture crossed its point of no return: an action is armed. */
        THRESHOLD,
        /** A finger crossed one bucket of a chart. */
        TEXTURE_LOW,
        /** A finger crossed the peak or an hour mark. */
        TEXTURE_PEAK,
        /** What you were waiting for arrived: a Claude session finished while you watched. */
        ARRIVAL,
    }

    data class Step(val primitive: Int, val scale: Float, val delayMs: Int = 0)

    sealed interface Effect {
        data class Primitives(val steps: List<Step>) : Effect
        data class Constant(val id: Int) : Effect
        data object None : Effect
    }

    // VibrationEffect.Composition primitives (API 30).
    const val CLICK = 1
    const val THUD = 2
    const val SPIN = 3
    const val QUICK_RISE = 4
    const val SLOW_RISE = 5
    const val QUICK_FALL = 6
    const val TICK_PRIMITIVE = 7
    const val LOW_TICK = 8
    val ALL_PRIMITIVES = setOf(CLICK, THUD, SPIN, QUICK_RISE, SLOW_RISE, QUICK_FALL, TICK_PRIMITIVE, LOW_TICK)

    // HapticFeedbackConstants (the View path honours the system setting).
    const val LONG_PRESS = 0
    const val VIRTUAL_KEY = 1
    const val CLOCK_TICK = 4
    const val CONTEXT_CLICK = 6
    const val TEXT_HANDLE_MOVE = 9
    const val CONFIRM = 16
    const val REJECT = 17
    const val GESTURE_THRESHOLD_ACTIVATE = 23
    const val SEGMENT_TICK = 26
    const val SEGMENT_FREQUENT_TICK = 27

    private const val API_27 = 27
    private const val API_30 = 30
    private const val API_34 = 34

    private val composed: Map<Feel, List<Step>> = mapOf(
        Feel.TICK to listOf(Step(TICK_PRIMITIVE, 0.5f)),
        Feel.CONFIRM to listOf(Step(CLICK, 1f)),
        Feel.REJECT to listOf(Step(THUD, 0.8f)),
        Feel.THRESHOLD to listOf(Step(QUICK_RISE, 0.5f)),
        Feel.TEXTURE_LOW to listOf(Step(LOW_TICK, 0.4f)),
        Feel.TEXTURE_PEAK to listOf(Step(CLICK, 0.7f)),
        Feel.ARRIVAL to listOf(Step(SLOW_RISE, 0.6f), Step(CLICK, 1f, delayMs = 40)),
    )

    fun of(feel: Feel, enabled: Boolean, primitives: Set<Int>, sdk: Int): Effect {
        if (!enabled) return Effect.None
        val steps = composed.getValue(feel)
        if (sdk >= API_30 && steps.all { it.primitive in primitives }) return Effect.Primitives(steps)
        return fallback(feel, sdk)?.let { Effect.Constant(it) } ?: Effect.None
    }

    private fun fallback(feel: Feel, sdk: Int): Int? = when (feel) {
        Feel.TICK, Feel.TEXTURE_PEAK -> if (sdk >= API_34) SEGMENT_TICK else CLOCK_TICK
        Feel.CONFIRM, Feel.ARRIVAL -> if (sdk >= API_30) CONFIRM else VIRTUAL_KEY
        Feel.REJECT -> if (sdk >= API_30) REJECT else LONG_PRESS
        Feel.THRESHOLD -> if (sdk >= API_34) GESTURE_THRESHOLD_ACTIVATE else CONTEXT_CLICK
        Feel.TEXTURE_LOW -> when {
            sdk >= API_34 -> SEGMENT_FREQUENT_TICK
            sdk >= API_27 -> TEXT_HANDLE_MOVE
            else -> null
        }
    }
}
