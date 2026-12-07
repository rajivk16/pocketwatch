package io.github.rajivk16.pocketwatch

import io.github.rajivk16.pocketwatch.core.Clock

/**
 * Arm-then-fire for action buttons: a first tap arms an action, a second tap on the same action within
 * [ARM_MS] fires it, so a pocket cannot start a Claude run. Thread-safe.
 */
class ActionArm(private val clock: Clock) {
    private var armedId: String? = null
    private var armedAt = 0L

    /** The action armed right now, or null (arming expires after [ARM_MS]). */
    @Synchronized
    fun armed(): String? = armedId?.takeIf { clock.elapsedMs() - armedAt < ARM_MS }

    /** Registers a tap on [id]; true means "fire now", false means it is now armed. */
    @Synchronized
    fun tap(id: String): Boolean {
        if (armed() == id) {
            armedId = null
            return true
        }
        armedId = id
        armedAt = clock.elapsedMs()
        return false
    }

    companion object {
        /** How long an armed action waits for the second tap. */
        const val ARM_MS = 4_000L
    }
}
