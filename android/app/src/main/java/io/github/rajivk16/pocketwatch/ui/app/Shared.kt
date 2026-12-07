package io.github.rajivk16.pocketwatch.ui.app

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import io.github.rajivk16.pocketwatch.ui.parts.animationsOn
import io.github.rajivk16.pocketwatch.ui.state.Readout

/** The app's shared-transition scope (container transform from a glance tile to its detail), or null. */
val LocalShared = compositionLocalOf<SharedTransitionScope?> { null }

/**
 * The container transform between a glance tile and its detail screen (M3: container transform for a
 * component that becomes a screen). The bounds travel on M3's default spatial spring; with reduced motion the
 * screens simply cross-fade.
 */
@Composable
fun Modifier.tileTransform(readout: Readout, visibility: AnimatedVisibilityScope): Modifier {
    val shared = LocalShared.current ?: return this
    if (!animationsOn()) return this
    val spring = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.geometry.Rect>()
    return with(shared) {
        this@tileTransform.sharedBounds(
            rememberSharedContentState("tile-${readout.name}"),
            visibility,
            boundsTransform = BoundsTransform { _, _ -> spring },
        )
    }
}
