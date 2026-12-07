package io.github.rajivk16.pocketwatch.widget.options

import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.theme.ThemeId
import io.github.rajivk16.pocketwatch.theme.Themes

/**
 * The accent a widget leads with: M3's three accent roles. Its [main] colours gauges and live data, its
 * [container] and [onContainer] fill the badge and the status chip; [second] is the role a second series uses.
 */
enum class Accent(val main: Role, val container: Role, val onContainer: Role, val second: Role) {
    PRIMARY(Role.PRIMARY, Role.PRIMARY_CONTAINER, Role.ON_PRIMARY_CONTAINER, Role.TERTIARY),
    SECONDARY(Role.SECONDARY, Role.SECONDARY_CONTAINER, Role.ON_SECONDARY_CONTAINER, Role.PRIMARY),
    TERTIARY(Role.TERTIARY, Role.TERTIARY_CONTAINER, Role.ON_TERTIARY_CONTAINER, Role.PRIMARY),
}

/** How a gauge is drawn: an M3 circular progress ring, a wavy one, or a straight linear bar. */
enum class GaugeStyle { RING, WAVE, BAR }

/** The figure a Pulse widget shows. */
enum class Figure { CPU, RAM, GPU, BATTERY, DISK, GPU_TEMP, GPU_POWER, WIFI }

/** How much history a sparkline spans. */
enum class SparkWindow(val seconds: Int) { S30(30), S60(60), S120(120) }

/** How much detail a widget shows when it has the room. */
enum class Density { COMPACT, DETAILED }

/** The theme one widget paints in: the app's (follows it when it changes) or a theme of its own. */
enum class ThemeChoice(val fixed: ThemeId?) {
    APP(null), WALLPAPER(ThemeId.WALLPAPER), EMBER(ThemeId.EMBER), TIDE(ThemeId.TIDE), FERN(ThemeId.FERN),
    ORCHID(ThemeId.ORCHID), SAFFRON(ThemeId.SAFFRON), LAGOON(ThemeId.LAGOON), BUBBLEGUM(ThemeId.BUBBLEGUM),
    NEBULA(ThemeId.NEBULA), GRAPHITE(ThemeId.GRAPHITE);

    /** The theme this choice paints in right now. */
    fun resolve(): ThemeId = Themes.usable(fixed ?: Themes.current.theme)
}

/** Everything a person can choose for one placed widget. Each widget kind uses the options its schema lists. */
data class WidgetOptions(
    val accent: Accent = Accent.PRIMARY,
    val gauge: GaugeStyle = GaugeStyle.BAR,
    val figure: Figure = Figure.CPU,
    val window: SparkWindow = SparkWindow.S60,
    val density: Density = Density.DETAILED,
    val theme: ThemeChoice = ThemeChoice.APP,
)

/**
 * One customisable aspect of a widget, with its choices, how it reads and writes [WidgetOptions], and the stored
 * name. Widget setup is generated from a kind's list of these, so adding an option is one entry here plus labels.
 */
enum class OptionKey(val stored: String, val choices: List<Enum<*>>) {
    ACCENT("accent", Accent.entries),
    GAUGE("gauge", GaugeStyle.entries),
    FIGURE("figure", Figure.entries),
    WINDOW("window", SparkWindow.entries),
    DENSITY("density", Density.entries),
    THEME("theme", ThemeChoice.entries);

    /** The current choice in [o]. */
    fun get(o: WidgetOptions): Enum<*> = when (this) {
        ACCENT -> o.accent
        GAUGE -> o.gauge
        FIGURE -> o.figure
        WINDOW -> o.window
        DENSITY -> o.density
        THEME -> o.theme
    }

    /** [o] with [choice] set; a choice of another option's type leaves [o] unchanged. */
    fun set(o: WidgetOptions, choice: Enum<*>): WidgetOptions = when {
        this == ACCENT && choice is Accent -> o.copy(accent = choice)
        this == GAUGE && choice is GaugeStyle -> o.copy(gauge = choice)
        this == FIGURE && choice is Figure -> o.copy(figure = choice)
        this == WINDOW && choice is SparkWindow -> o.copy(window = choice)
        this == DENSITY && choice is Density -> o.copy(density = choice)
        this == THEME && choice is ThemeChoice -> o.copy(theme = choice)
        else -> o
    }

    /** The choice stored as [name], or null if unknown (an older or newer app wrote it). */
    fun parse(name: String?): Enum<*>? = choices.firstOrNull { it.name == name }
}
