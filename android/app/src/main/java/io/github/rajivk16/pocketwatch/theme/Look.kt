package io.github.rajivk16.pocketwatch.theme

/**
 * The 48 M3 colour roles, in the order `tools/m3themes.mjs` writes them (and Compose's `ColorScheme` lists
 * them). Layouts, widgets and screens speak in roles; a [Palette] turns a role into a colour.
 */
enum class Role {
    PRIMARY, ON_PRIMARY, PRIMARY_CONTAINER, ON_PRIMARY_CONTAINER, INVERSE_PRIMARY,
    SECONDARY, ON_SECONDARY, SECONDARY_CONTAINER, ON_SECONDARY_CONTAINER,
    TERTIARY, ON_TERTIARY, TERTIARY_CONTAINER, ON_TERTIARY_CONTAINER,
    BACKGROUND, ON_BACKGROUND, SURFACE, ON_SURFACE, SURFACE_VARIANT, ON_SURFACE_VARIANT, SURFACE_TINT,
    INVERSE_SURFACE, INVERSE_ON_SURFACE, ERROR, ON_ERROR, ERROR_CONTAINER, ON_ERROR_CONTAINER,
    OUTLINE, OUTLINE_VARIANT, SCRIM, SURFACE_BRIGHT, SURFACE_DIM,
    SURFACE_CONTAINER, SURFACE_CONTAINER_HIGH, SURFACE_CONTAINER_HIGHEST, SURFACE_CONTAINER_LOW, SURFACE_CONTAINER_LOWEST,
    PRIMARY_FIXED, PRIMARY_FIXED_DIM, ON_PRIMARY_FIXED, ON_PRIMARY_FIXED_VARIANT,
    SECONDARY_FIXED, SECONDARY_FIXED_DIM, ON_SECONDARY_FIXED, ON_SECONDARY_FIXED_VARIANT,
    TERTIARY_FIXED, TERTIARY_FIXED_DIM, ON_TERTIARY_FIXED, ON_TERTIARY_FIXED_VARIANT,
}

/** A complete scheme: one opaque ARGB colour per [Role], light or [dark]. */
class Palette(private val argb: IntArray, val dark: Boolean) {
    init {
        require(argb.size == Role.entries.size) { "a palette needs ${Role.entries.size} roles, got ${argb.size}" }
    }

    /** The colour of [role]. */
    operator fun get(role: Role): Int = argb[role.ordinal]

    override fun equals(other: Any?): Boolean = other is Palette && other.dark == dark && other.argb.contentEquals(argb)

    override fun hashCode(): Int = argb.contentHashCode() * HASH + dark.hashCode()

    private companion object {
        const val HASH = 31
    }
}

/**
 * The 35 shapes of the M3 shape library (`MaterialShapes`), by name, so pure code (layouts, the Live verdict)
 * can choose one without Android or Compose. `ui.theme.Shapes` and the widget painter turn them into polygons.
 */
enum class Silhouette {
    CIRCLE, SQUARE, SLANTED, ARCH, FAN, ARROW, SEMI_CIRCLE, OVAL, PILL, TRIANGLE, DIAMOND, CLAM_SHELL, PENTAGON, GEM,
    SUNNY, VERY_SUNNY, COOKIE_4, COOKIE_6, COOKIE_7, COOKIE_9, COOKIE_12, GHOSTISH, CLOVER_4, CLOVER_8, BURST,
    SOFT_BURST, BOOM, SOFT_BOOM, FLOWER, PUFFY, PUFFY_DIAMOND, PIXEL_CIRCLE, PIXEL_TRIANGLE, BUN, HEART,
}

/**
 * The themes, by stored name, in picker order. [rond] is Google Sans Flex's roundness (`ROND`, 0 to 100) for the
 * theme: shape and type share roundness in M3, so a sharp theme gets sharp letters. [signature] is the shape the
 * theme card and the pairing screen wear. [WALLPAPER] takes its colours from the system (Android 12+).
 */
enum class ThemeId(val rond: Float, val signature: Silhouette) {
    WALLPAPER(50f, Silhouette.COOKIE_9),
    EMBER(60f, Silhouette.SUNNY),
    TIDE(40f, Silhouette.COOKIE_12),
    FERN(70f, Silhouette.CLOVER_4),
    ORCHID(100f, Silhouette.FLOWER),
    SAFFRON(50f, Silhouette.VERY_SUNNY),
    LAGOON(60f, Silhouette.PUFFY),
    BUBBLEGUM(100f, Silhouette.HEART),
    NEBULA(80f, Silhouette.SOFT_BURST),
    GRAPHITE(0f, Silhouette.SQUARE),
}

/** Light, dark, or whatever the system says. */
enum class Appearance { SYSTEM, LIGHT, DARK }

/** The three M3 contrast levels (standard; medium, at least 3:1; high, 7:1). */
enum class Contrast { STANDARD, MEDIUM, HIGH }

/** Everything the person chose about the look: a theme, light or dark, and a contrast level. */
data class Look(val theme: ThemeId = ThemeId.WALLPAPER, val appearance: Appearance = Appearance.SYSTEM, val contrast: Contrast = Contrast.STANDARD) {
    /** True when this look is dark, given whether the [systemDark]. */
    fun dark(systemDark: Boolean): Boolean = when (appearance) {
        Appearance.SYSTEM -> systemDark
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
}
