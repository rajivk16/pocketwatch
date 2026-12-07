package io.github.rajivk16.pocketwatch.theme

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.toArgb
import androidx.graphics.shapes.RoundedPolygon
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The chosen [Look], stored in its own preferences file, and the palettes it resolves to. One per process;
 * [load] once at application start. Choosing a look tells every listener (the app reprints its widgets and the
 * activities recompose).
 */
object Themes {
    private const val FILE = "look"
    private const val KEY_THEME = "theme"
    private const val KEY_APPEARANCE = "appearance"
    private const val KEY_CONTRAST = "contrast"

    private val listeners = CopyOnWriteArrayList<(Look) -> Unit>()

    /** The look in force. */
    @Volatile
    var current: Look = Look()
        private set

    /** Reads the stored look (unknown names fall back to the defaults). */
    fun load(ctx: Context) {
        val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        current = Look(
            ThemeId.entries.firstOrNull { it.name == sp.getString(KEY_THEME, null) } ?: default(),
            Appearance.entries.firstOrNull { it.name == sp.getString(KEY_APPEARANCE, null) } ?: Appearance.SYSTEM,
            Contrast.entries.firstOrNull { it.name == sp.getString(KEY_CONTRAST, null) } ?: Contrast.STANDARD,
        )
    }

    /** Stores [look] and tells the listeners, unless it is the look in force. */
    fun choose(ctx: Context, look: Look) {
        if (look == current) return
        current = look
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME, look.theme.name)
            .putString(KEY_APPEARANCE, look.appearance.name)
            .putString(KEY_CONTRAST, look.contrast.name)
            .apply()
        listeners.forEach { it(look) }
    }

    /** Calls [l] after every change. */
    fun listen(l: (Look) -> Unit) {
        listeners += l
    }

    /** Stops calling [l]. */
    fun unlisten(l: (Look) -> Unit) {
        listeners -= l
    }

    /** Wallpaper colours where the system has them (Android 12+), else Ember. */
    fun default(): ThemeId = if (dynamicAvailable) ThemeId.WALLPAPER else ThemeId.EMBER

    /** True when the system offers wallpaper colours. */
    val dynamicAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** The theme [id] resolves to on this device (Wallpaper becomes Ember before Android 12). */
    fun usable(id: ThemeId): ThemeId = if (id == ThemeId.WALLPAPER && !dynamicAvailable) ThemeId.EMBER else id

    /** True when the system is in night mode. */
    fun systemDark(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** True when [look] paints dark right now. */
    fun dark(ctx: Context, look: Look = current): Boolean = look.dark(systemDark(ctx))

    /**
     * The palette of theme [id] in [dark] at [contrast]. Wallpaper colours come from the system, which applies the
     * system's own contrast setting (Android 14+), so [contrast] does not apply to them.
     */
    fun palette(ctx: Context, id: ThemeId, dark: Boolean, contrast: Contrast): Palette {
        val use = usable(id)
        if (use == ThemeId.WALLPAPER && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val scheme = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            return Palette(scheme.argb(), dark)
        }
        return Palette(Schemes.of(use.ordinal - 1, dark, contrast.ordinal), dark)
    }

    /** The palette of the look in force. */
    fun palette(ctx: Context, look: Look = current): Palette = palette(ctx, look.theme, dark(ctx, look), look.contrast)

    /** The seed colour shown on [id]'s card (Wallpaper: the system's primary). */
    fun seed(ctx: Context, id: ThemeId): Int =
        if (usable(id) == ThemeId.WALLPAPER) palette(ctx, id, dark = false, Contrast.STANDARD)[Role.PRIMARY] else Schemes.SEEDS[usable(id).ordinal - 1]

    private fun ColorScheme.argb(): IntArray = intArrayOf(
        primary.toArgb(), onPrimary.toArgb(), primaryContainer.toArgb(), onPrimaryContainer.toArgb(), inversePrimary.toArgb(),
        secondary.toArgb(), onSecondary.toArgb(), secondaryContainer.toArgb(), onSecondaryContainer.toArgb(),
        tertiary.toArgb(), onTertiary.toArgb(), tertiaryContainer.toArgb(), onTertiaryContainer.toArgb(),
        background.toArgb(), onBackground.toArgb(), surface.toArgb(), onSurface.toArgb(), surfaceVariant.toArgb(),
        onSurfaceVariant.toArgb(), surfaceTint.toArgb(), inverseSurface.toArgb(), inverseOnSurface.toArgb(),
        error.toArgb(), onError.toArgb(), errorContainer.toArgb(), onErrorContainer.toArgb(),
        outline.toArgb(), outlineVariant.toArgb(), scrim.toArgb(), surfaceBright.toArgb(), surfaceDim.toArgb(),
        surfaceContainer.toArgb(), surfaceContainerHigh.toArgb(), surfaceContainerHighest.toArgb(),
        surfaceContainerLow.toArgb(), surfaceContainerLowest.toArgb(),
        primaryFixed.toArgb(), primaryFixedDim.toArgb(), onPrimaryFixed.toArgb(), onPrimaryFixedVariant.toArgb(),
        secondaryFixed.toArgb(), secondaryFixedDim.toArgb(), onSecondaryFixed.toArgb(), onSecondaryFixedVariant.toArgb(),
        tertiaryFixed.toArgb(), tertiaryFixedDim.toArgb(), onTertiaryFixed.toArgb(), onTertiaryFixedVariant.toArgb(),
    )
}

/** The polygon of each [Silhouette], from the M3 shape library. Safe from any thread. */
val Silhouette.polygon: RoundedPolygon
    get() = when (this) {
        Silhouette.CIRCLE -> MaterialShapes.Circle
        Silhouette.SQUARE -> MaterialShapes.Square
        Silhouette.SLANTED -> MaterialShapes.Slanted
        Silhouette.ARCH -> MaterialShapes.Arch
        Silhouette.FAN -> MaterialShapes.Fan
        Silhouette.ARROW -> MaterialShapes.Arrow
        Silhouette.SEMI_CIRCLE -> MaterialShapes.SemiCircle
        Silhouette.OVAL -> MaterialShapes.Oval
        Silhouette.PILL -> MaterialShapes.Pill
        Silhouette.TRIANGLE -> MaterialShapes.Triangle
        Silhouette.DIAMOND -> MaterialShapes.Diamond
        Silhouette.CLAM_SHELL -> MaterialShapes.ClamShell
        Silhouette.PENTAGON -> MaterialShapes.Pentagon
        Silhouette.GEM -> MaterialShapes.Gem
        Silhouette.SUNNY -> MaterialShapes.Sunny
        Silhouette.VERY_SUNNY -> MaterialShapes.VerySunny
        Silhouette.COOKIE_4 -> MaterialShapes.Cookie4Sided
        Silhouette.COOKIE_6 -> MaterialShapes.Cookie6Sided
        Silhouette.COOKIE_7 -> MaterialShapes.Cookie7Sided
        Silhouette.COOKIE_9 -> MaterialShapes.Cookie9Sided
        Silhouette.COOKIE_12 -> MaterialShapes.Cookie12Sided
        Silhouette.GHOSTISH -> MaterialShapes.Ghostish
        Silhouette.CLOVER_4 -> MaterialShapes.Clover4Leaf
        Silhouette.CLOVER_8 -> MaterialShapes.Clover8Leaf
        Silhouette.BURST -> MaterialShapes.Burst
        Silhouette.SOFT_BURST -> MaterialShapes.SoftBurst
        Silhouette.BOOM -> MaterialShapes.Boom
        Silhouette.SOFT_BOOM -> MaterialShapes.SoftBoom
        Silhouette.FLOWER -> MaterialShapes.Flower
        Silhouette.PUFFY -> MaterialShapes.Puffy
        Silhouette.PUFFY_DIAMOND -> MaterialShapes.PuffyDiamond
        Silhouette.PIXEL_CIRCLE -> MaterialShapes.PixelCircle
        Silhouette.PIXEL_TRIANGLE -> MaterialShapes.PixelTriangle
        Silhouette.BUN -> MaterialShapes.Bun
        Silhouette.HEART -> MaterialShapes.Heart
    }
