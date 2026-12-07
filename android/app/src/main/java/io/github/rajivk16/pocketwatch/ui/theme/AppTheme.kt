package io.github.rajivk16.pocketwatch.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.rajivk16.pocketwatch.R
import io.github.rajivk16.pocketwatch.theme.Look
import io.github.rajivk16.pocketwatch.theme.Palette
import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.theme.ThemeId
import io.github.rajivk16.pocketwatch.theme.Themes

/** What the app's composables know about the look beyond Material's own theme: the theme and its roundness. */
data class LookInfo(val look: Look, val theme: ThemeId, val dark: Boolean) {
    /** Google Sans Flex roundness. */
    val rond: Float get() = theme.rond
}

/** The look in force for the composition. */
val LocalLook = staticCompositionLocalOf { LookInfo(Look(), ThemeId.EMBER, dark = false) }

/** The stored look as state: recomposes when the person picks another theme, appearance or contrast. */
@Composable
fun rememberLook(): State<Look> {
    val state = remember { mutableStateOf(Themes.current) }
    DisposableEffect(Unit) {
        val l: (Look) -> Unit = { state.value = it }
        Themes.listen(l)
        onDispose { Themes.unlisten(l) }
    }
    return state
}

/**
 * The app's Material 3 Expressive theme: the look's palette (colours cross-fade on the default effects spring when
 * it changes, M3: colour never overshoots), Google Sans Flex at the theme's roundness with the emphasized type
 * scale, the M3 shape scale and the expressive motion scheme.
 */
@Composable
fun AppTheme(look: Look = rememberLook().value, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = look.dark(isSystemInDarkTheme())
    val theme = Themes.usable(look.theme)
    val palette = remember(look, dark) { Themes.palette(ctx, theme, dark, look.contrast) }
    val scheme = animatedScheme(palette)
    val type = remember(theme.rond) { typography(theme.rond) }
    CompositionLocalProvider(LocalLook provides LookInfo(look, theme, dark)) {
        MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), shapes = Shapes(), typography = type, content = content)
    }
}

/** [Palette] as Compose colours, without animation (previews, widget setup). */
fun Palette.toScheme(): ColorScheme = scheme { Color(this[it]) }

@Composable
private fun animatedScheme(p: Palette): ColorScheme {
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val colors = Role.entries.map { r -> animateColorAsState(Color(p[r]), spec, label = r.name).value }
    return scheme { colors[it.ordinal] }
}

private fun scheme(c: (Role) -> Color): ColorScheme = lightColorScheme(
    primary = c(Role.PRIMARY), onPrimary = c(Role.ON_PRIMARY), primaryContainer = c(Role.PRIMARY_CONTAINER),
    onPrimaryContainer = c(Role.ON_PRIMARY_CONTAINER), inversePrimary = c(Role.INVERSE_PRIMARY),
    secondary = c(Role.SECONDARY), onSecondary = c(Role.ON_SECONDARY), secondaryContainer = c(Role.SECONDARY_CONTAINER),
    onSecondaryContainer = c(Role.ON_SECONDARY_CONTAINER),
    tertiary = c(Role.TERTIARY), onTertiary = c(Role.ON_TERTIARY), tertiaryContainer = c(Role.TERTIARY_CONTAINER),
    onTertiaryContainer = c(Role.ON_TERTIARY_CONTAINER),
    background = c(Role.BACKGROUND), onBackground = c(Role.ON_BACKGROUND), surface = c(Role.SURFACE), onSurface = c(Role.ON_SURFACE),
    surfaceVariant = c(Role.SURFACE_VARIANT), onSurfaceVariant = c(Role.ON_SURFACE_VARIANT), surfaceTint = c(Role.SURFACE_TINT),
    inverseSurface = c(Role.INVERSE_SURFACE), inverseOnSurface = c(Role.INVERSE_ON_SURFACE),
    error = c(Role.ERROR), onError = c(Role.ON_ERROR), errorContainer = c(Role.ERROR_CONTAINER), onErrorContainer = c(Role.ON_ERROR_CONTAINER),
    outline = c(Role.OUTLINE), outlineVariant = c(Role.OUTLINE_VARIANT), scrim = c(Role.SCRIM),
    surfaceBright = c(Role.SURFACE_BRIGHT), surfaceDim = c(Role.SURFACE_DIM), surfaceContainer = c(Role.SURFACE_CONTAINER),
    surfaceContainerHigh = c(Role.SURFACE_CONTAINER_HIGH), surfaceContainerHighest = c(Role.SURFACE_CONTAINER_HIGHEST),
    surfaceContainerLow = c(Role.SURFACE_CONTAINER_LOW), surfaceContainerLowest = c(Role.SURFACE_CONTAINER_LOWEST),
    primaryFixed = c(Role.PRIMARY_FIXED), primaryFixedDim = c(Role.PRIMARY_FIXED_DIM), onPrimaryFixed = c(Role.ON_PRIMARY_FIXED),
    onPrimaryFixedVariant = c(Role.ON_PRIMARY_FIXED_VARIANT),
    secondaryFixed = c(Role.SECONDARY_FIXED), secondaryFixedDim = c(Role.SECONDARY_FIXED_DIM), onSecondaryFixed = c(Role.ON_SECONDARY_FIXED),
    onSecondaryFixedVariant = c(Role.ON_SECONDARY_FIXED_VARIANT),
    tertiaryFixed = c(Role.TERTIARY_FIXED), tertiaryFixedDim = c(Role.TERTIARY_FIXED_DIM), onTertiaryFixed = c(Role.ON_TERTIARY_FIXED),
    onTertiaryFixedVariant = c(Role.ON_TERTIARY_FIXED_VARIANT),
)

// ---------------------------------------------------------------- type

/**
 * The three weights of the whole app (taste: one for reading, one for labels and titles, one for figures and
 * emphasis). Every style below uses one of them; "emphasized" M3 slots step up by one, never past [SEMIBOLD].
 */
const val REGULAR = 400
const val MEDIUM = 500
const val SEMIBOLD = 600

private val WEIGHTS = intArrayOf(REGULAR, MEDIUM, SEMIBOLD)

/** Google Sans Flex at roundness [rond], one instance per weight; [opsz] pins the optical size (display faces). */
fun flex(rond: Float, opsz: Float? = null): FontFamily = FontFamily(
    WEIGHTS.map { w ->
        val settings = listOfNotNull(FontVariation.weight(w), FontVariation.Setting("ROND", rond), opsz?.let { FontVariation.Setting("opsz", it) })
        Font(R.font.gsflex, FontWeight(w), variationSettings = FontVariation.Settings(*settings.toTypedArray()))
    },
)

/** Google Sans Code, for addresses, output and fingerprints. */
val Code: FontFamily = FontFamily(
    Font(R.font.gscode, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(REGULAR))),
    Font(R.font.gscode, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(MEDIUM))),
)

/** Tabular figures, for every number that updates. */
const val TABULAR = "tnum"

/**
 * The app's type scale, in Google Sans Flex. One size ladder (12 / 14 / 16 / 22 / 24 / 28 / 32 / 40, plus the
 * figures) on a 4 dp baseline, three weights, and tracking that tightens as type grows: display and headline
 * slightly negative at a large optical size, body at zero (M3's stock +0.25 to +0.5 sp read as spaced-out in this
 * face), labels a touch positive so 12 sp stays crisp. Each step down shrinks in size *and* weight.
 */
fun typography(rond: Float): Typography {
    val brand = flex(rond, opsz = BRAND_OPSZ)
    val plain = flex(rond)
    fun style(family: FontFamily, size: Int, line: Int, weight: Int, trackEm: Float) = TextStyle(
        fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight),
        letterSpacing = trackEm.em, fontFeatureSettings = TABULAR,
    )
    fun TextStyle.up() = copy(fontWeight = FontWeight(minOf(SEMIBOLD, fontWeight!!.weight + 100)))
    val displayL = style(brand, 40, 48, MEDIUM, -0.02f)
    val displayM = style(brand, 36, 44, MEDIUM, -0.02f)
    val displayS = style(brand, 32, 40, MEDIUM, -0.015f)
    val headlineL = style(brand, 28, 36, MEDIUM, -0.01f)
    val headlineM = style(brand, 24, 32, MEDIUM, -0.01f)
    val headlineS = style(brand, 22, 28, MEDIUM, -0.005f)
    val titleL = style(brand, 22, 28, MEDIUM, 0f)
    val titleM = style(plain, 16, 24, MEDIUM, 0f)
    val titleS = style(plain, 14, 20, MEDIUM, 0.005f)
    val bodyL = style(plain, 16, 24, REGULAR, 0f)
    val bodyM = style(plain, 14, 20, REGULAR, 0f)
    val bodyS = style(plain, 12, 16, REGULAR, 0.01f)
    val labelL = style(plain, 14, 20, MEDIUM, 0.005f)
    val labelM = style(plain, 12, 16, MEDIUM, 0.02f)
    val labelS = style(plain, 12, 16, MEDIUM, 0.03f)
    return Typography(
        displayLarge = displayL, displayMedium = displayM, displaySmall = displayS,
        headlineLarge = headlineL, headlineMedium = headlineM, headlineSmall = headlineS,
        titleLarge = titleL, titleMedium = titleM, titleSmall = titleS,
        bodyLarge = bodyL, bodyMedium = bodyM, bodySmall = bodyS,
        labelLarge = labelL, labelMedium = labelM, labelSmall = labelS,
        displayLargeEmphasized = displayL.up(), displayMediumEmphasized = displayM.up(), displaySmallEmphasized = displayS.up(),
        headlineLargeEmphasized = headlineL.up(), headlineMediumEmphasized = headlineM.up(), headlineSmallEmphasized = headlineS.up(),
        titleLargeEmphasized = titleL.up(), titleMediumEmphasized = titleM.up(), titleSmallEmphasized = titleS.up(),
        bodyLargeEmphasized = bodyL.up(), bodyMediumEmphasized = bodyM.up(), bodySmallEmphasized = bodyS.up(),
        labelLargeEmphasized = labelL.up(), labelMediumEmphasized = labelM.up(), labelSmallEmphasized = labelS.up(),
    )
}

/**
 * The figures (the Live hero and the reading cards), at [size] sp: tabular, display optical size, tracked in.
 * Large figures (48 sp and up) carry presence by size, so they sit at [MEDIUM]; smaller ones at [SEMIBOLD].
 */
@Composable
fun figureStyle(size: Float): TextStyle {
    val rond = LocalLook.current.rond
    val family = remember(rond) { flex(rond, opsz = BRAND_OPSZ) }
    val weight = if (size >= LARGE_FIGURE) MEDIUM else SEMIBOLD
    return TextStyle(
        fontFamily = family, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = (size * FIGURE_LINE).sp,
        letterSpacing = FIGURE_TRACK.em, fontFeatureSettings = TABULAR,
    )
}

private const val LARGE_FIGURE = 48f
private const val FIGURE_TRACK = -0.02f
private const val BRAND_OPSZ = 48f
private const val FIGURE_LINE = 1.05f
