package io.github.rajivk16.pocketwatch.widget.layout

import io.github.rajivk16.pocketwatch.data.LaptopView
import io.github.rajivk16.pocketwatch.widget.kit.DisplayList
import io.github.rajivk16.pocketwatch.widget.kit.TextMeasurer
import io.github.rajivk16.pocketwatch.widget.options.OptionKey
import io.github.rajivk16.pocketwatch.widget.options.WidgetOptions

/** The size a widget prints at, in dp, as the launcher reports it. */
data class Frame(val w: Float, val h: Float)

/**
 * What a layout needs from the outside world, injected so layouts stay pure: text measurement, the words,
 * the time (for "seen 4:21" and the run progress line), how a wall-clock time reads and the corner radius.
 */
class Env(
    val measurer: TextMeasurer,
    val words: Words,
    val nowMs: Long,
    val clockText: (Long) -> String,
    /** The widget's corner radius: the launcher's (Android 12+) or [DEFAULT_RADIUS]. */
    val radius: Float = DEFAULT_RADIUS,
) {
    companion object {
        /** Corner radius when the system does not say (decision: 24 dp, between M3 large-increased and extra large). */
        const val DEFAULT_RADIUS = 24f
    }
}

/** Everything one widget shows: the repository's [view], its [options] and the action armed right now. */
data class Scene(val view: LaptopView, val options: WidgetOptions, val armedId: String? = null)

/** A widget's composition: a pure function from scene and size to a display list. */
fun interface WidgetLayout {
    /** Composes [scene] at [frame]. */
    fun compose(scene: Scene, frame: Frame, env: Env): DisplayList
}

/**
 * The eight widgets (SPEC section 4): their layout, the options their Widget setup offers, and the size they
 * are previewed at (their target cells on a typical launcher).
 */
enum class Kind(val layout: WidgetLayout, val options: List<OptionKey>, val preview: Frame) {
    VITALS(VitalsLayout, listOf(OptionKey.ACCENT, OptionKey.GAUGE, OptionKey.WINDOW, OptionKey.DENSITY, OptionKey.THEME), Frame(360f, 190f)),
    VITALS_XL(VitalsXlLayout, listOf(OptionKey.ACCENT, OptionKey.GAUGE, OptionKey.WINDOW, OptionKey.DENSITY, OptionKey.THEME), Frame(360f, 400f)),
    PULSE(PulseLayout, listOf(OptionKey.FIGURE, OptionKey.ACCENT, OptionKey.GAUGE, OptionKey.WINDOW, OptionKey.THEME), Frame(180f, 110f)),
    CLAUDE(ClaudeLayout, listOf(OptionKey.ACCENT, OptionKey.THEME), Frame(180f, 180f)),
    SESSIONS(SessionsLayout, listOf(OptionKey.ACCENT, OptionKey.GAUGE, OptionKey.DENSITY, OptionKey.THEME), Frame(360f, 190f)),
    NETWORK(NetworkLayout, listOf(OptionKey.ACCENT, OptionKey.WINDOW, OptionKey.THEME), Frame(180f, 180f)),
    POWER(PowerLayout, listOf(OptionKey.ACCENT, OptionKey.THEME), Frame(180f, 180f)),
    ACTIONS(ActionsLayout, listOf(OptionKey.ACCENT, OptionKey.DENSITY, OptionKey.THEME), Frame(360f, 190f));

    /** Composes this widget. */
    fun compose(scene: Scene, frame: Frame, env: Env): DisplayList = layout.compose(scene, frame, env)
}
