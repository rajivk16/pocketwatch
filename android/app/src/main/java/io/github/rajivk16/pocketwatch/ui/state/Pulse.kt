package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.theme.Silhouette

/**
 * How the laptop's *pulse* looks (DESIGN "The pulse"): one calm [silhouette] while the laptop answers (a twelve-scallop
 * cookie, whatever the verdict) and a circle while it does not (null while connecting: the loading indicator plays
 * instead). The verdict shows in colour only: the [container] fill with [content] on it, and the [ring] that traces
 * the processor [load] (0 to 1, null without a reading) around the shape. [turnMs] is one slow turn (null at rest).
 */
data class PulseLook(
    val silhouette: Silhouette?,
    val container: Role,
    val content: Role,
    val ring: Role,
    val load: Float?,
    val turnMs: Long?,
)

/** Pure mapping from a [Condition] to its [PulseLook]. */
object Pulses {
    /** One turn at idle. */
    const val SLOWEST_TURN_MS = 72_000L

    /** One turn flat out: still slow enough to read as breathing, not spinning. */
    const val FASTEST_TURN_MS = 24_000L

    /** The shape while the laptop answers. */
    val LIVE = Silhouette.COOKIE_12

    /** The shape while it does not. */
    val RESTING = Silhouette.CIRCLE

    private const val PERCENT = 100.0

    /** The pulse of [c]. */
    fun of(c: Condition): PulseLook {
        val shape = when (c.headline) {
            Headline.CONNECTING -> null
            Headline.ASLEEP, Headline.OFF_WIFI, Headline.REPAIR, Headline.LOCKED -> RESTING
            else -> if (c.live) LIVE else RESTING
        }
        val (container, content, ring) = when (c.mood) {
            Mood.CALM -> Triple(Role.PRIMARY_CONTAINER, Role.ON_PRIMARY_CONTAINER, Role.PRIMARY)
            Mood.WARM -> Triple(Role.TERTIARY_CONTAINER, Role.ON_TERTIARY_CONTAINER, Role.TERTIARY)
            Mood.ALERT -> Triple(Role.ERROR_CONTAINER, Role.ON_ERROR_CONTAINER, Role.ERROR)
            Mood.GHOST -> Triple(Role.SURFACE_CONTAINER_HIGHEST, Role.ON_SURFACE_VARIANT, Role.OUTLINE)
        }
        val load = if (c.live) c.cpu?.let { (it / PERCENT).toFloat().coerceIn(0f, 1f) } else null
        return PulseLook(shape, container, content, ring, load, if (c.live) turn(c.cpu) else null)
    }

    /** One turn's length at [cpu] percent: from [SLOWEST_TURN_MS] idle to [FASTEST_TURN_MS] flat out. */
    fun turn(cpu: Int?): Long {
        val load = ((cpu ?: 0) / PERCENT).coerceIn(0.0, 1.0)
        return (SLOWEST_TURN_MS + (FASTEST_TURN_MS - SLOWEST_TURN_MS) * load).toLong()
    }
}
