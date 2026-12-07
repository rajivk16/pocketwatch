package io.github.rajivk16.pocketwatch.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import io.github.rajivk16.pocketwatch.theme.Role

/** The colour of [role] in the theme in force. */
@Composable
@ReadOnlyComposable
fun color(role: Role): Color = MaterialTheme.colorScheme.of(role)

/** The colour of [role] in this scheme. */
fun ColorScheme.of(role: Role): Color = when (role) {
    Role.PRIMARY -> primary
    Role.ON_PRIMARY -> onPrimary
    Role.PRIMARY_CONTAINER -> primaryContainer
    Role.ON_PRIMARY_CONTAINER -> onPrimaryContainer
    Role.INVERSE_PRIMARY -> inversePrimary
    Role.SECONDARY -> secondary
    Role.ON_SECONDARY -> onSecondary
    Role.SECONDARY_CONTAINER -> secondaryContainer
    Role.ON_SECONDARY_CONTAINER -> onSecondaryContainer
    Role.TERTIARY -> tertiary
    Role.ON_TERTIARY -> onTertiary
    Role.TERTIARY_CONTAINER -> tertiaryContainer
    Role.ON_TERTIARY_CONTAINER -> onTertiaryContainer
    Role.BACKGROUND -> background
    Role.ON_BACKGROUND -> onBackground
    Role.SURFACE -> surface
    Role.ON_SURFACE -> onSurface
    Role.SURFACE_VARIANT -> surfaceVariant
    Role.ON_SURFACE_VARIANT -> onSurfaceVariant
    Role.SURFACE_TINT -> surfaceTint
    Role.INVERSE_SURFACE -> inverseSurface
    Role.INVERSE_ON_SURFACE -> inverseOnSurface
    Role.ERROR -> error
    Role.ON_ERROR -> onError
    Role.ERROR_CONTAINER -> errorContainer
    Role.ON_ERROR_CONTAINER -> onErrorContainer
    Role.OUTLINE -> outline
    Role.OUTLINE_VARIANT -> outlineVariant
    Role.SCRIM -> scrim
    Role.SURFACE_BRIGHT -> surfaceBright
    Role.SURFACE_DIM -> surfaceDim
    Role.SURFACE_CONTAINER -> surfaceContainer
    Role.SURFACE_CONTAINER_HIGH -> surfaceContainerHigh
    Role.SURFACE_CONTAINER_HIGHEST -> surfaceContainerHighest
    Role.SURFACE_CONTAINER_LOW -> surfaceContainerLow
    Role.SURFACE_CONTAINER_LOWEST -> surfaceContainerLowest
    Role.PRIMARY_FIXED -> primaryFixed
    Role.PRIMARY_FIXED_DIM -> primaryFixedDim
    Role.ON_PRIMARY_FIXED -> onPrimaryFixed
    Role.ON_PRIMARY_FIXED_VARIANT -> onPrimaryFixedVariant
    Role.SECONDARY_FIXED -> secondaryFixed
    Role.SECONDARY_FIXED_DIM -> secondaryFixedDim
    Role.ON_SECONDARY_FIXED -> onSecondaryFixed
    Role.ON_SECONDARY_FIXED_VARIANT -> onSecondaryFixedVariant
    Role.TERTIARY_FIXED -> tertiaryFixed
    Role.TERTIARY_FIXED_DIM -> tertiaryFixedDim
    Role.ON_TERTIARY_FIXED -> onTertiaryFixed
    Role.ON_TERTIARY_FIXED_VARIANT -> onTertiaryFixedVariant
}
