package io.github.rajivk16.pocketwatch.ui.parts

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import io.github.rajivk16.pocketwatch.theme.Silhouette
import io.github.rajivk16.pocketwatch.theme.polygon
import io.github.rajivk16.pocketwatch.ui.state.PulseLook
import io.github.rajivk16.pocketwatch.ui.state.Pulses
import io.github.rajivk16.pocketwatch.ui.theme.color

/** True unless the person turned animations off (Settings, animator duration scale 0). */
fun animationsOn(): Boolean = ValueAnimator.areAnimatorsEnabled()

/** False under a screen that is kept alive but hidden (a tab not on show): its ongoing motion pauses. */
val LocalActive = androidx.compose.runtime.compositionLocalOf { true }

/** True when ongoing motion may run here: animations on, and the screen is on show ([LocalActive]). */
@Composable
fun motionOn(): Boolean = animationsOn() && LocalActive.current

/**
 * The laptop's *pulse* (hero moment 1, DESIGN): a calm shape filled with the mood's container that turns very slowly
 * while the laptop answers, ringed by M3's wavy progress indicator tracing the processor load (the waves deepen as
 * the load rises, so a busy laptop *looks* busier without the shape changing). It morphs once, gently, between the
 * live cookie and the resting circle, and swells slightly (fast spatial) each time [beat] changes (a fresh reading).
 * [content] sits on top, unrotated. While connecting (no silhouette) M3's loading indicator plays instead.
 */
@Composable
fun Pulse(look: PulseLook, beat: Long, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val container by animateColorAsState(color(look.container), effects, label = "pulse.color")
    val ringColor by animateColorAsState(color(look.ring), effects, label = "pulse.ring")
    val target = look.silhouette
    var from by remember { mutableStateOf(target ?: Pulses.LIVE) }
    var to by remember { mutableStateOf(target ?: Pulses.LIVE) }
    val progress = remember { Animatable(1f) }
    val spatial = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val fast = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val motion = motionOn()
    LaunchedEffect(target) {
        if (target == null || target == to) return@LaunchedEffect
        from = to
        to = target
        if (!motion) return@LaunchedEffect
        progress.snapTo(0f)
        progress.animateTo(1f, spatial)
    }
    val turn = remember { Animatable(0f) }
    LaunchedEffect(look.turnMs, motion) {
        val ms = look.turnMs
        if (ms == null || !motion) return@LaunchedEffect
        while (true) {
            val start = turn.value % FULL
            turn.snapTo(start)
            turn.animateTo(start + FULL, tween(ms.toInt(), easing = LinearEasing))
        }
    }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(beat) {
        if (!motion || beat == 0L) return@LaunchedEffect
        scale.animateTo(BEAT, fast)
        scale.animateTo(1f, fast)
    }
    val load by animateFloatAsState(look.load ?: 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "pulse.load")
    Box(modifier, contentAlignment = Alignment.Center) {
        if (target == null) {
            LoadingIndicator(Modifier.matchParentSize(), color = color(look.content))
        } else {
            if (look.load != null) {
                val density = LocalDensity.current
                val stroke = with(density) { Stroke(RING_DP.dp.toPx(), cap = StrokeCap.Round) }
                CircularWavyProgressIndicator(
                    progress = { load },
                    modifier = Modifier.matchParentSize(),
                    color = ringColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    stroke = stroke,
                    trackStroke = stroke,
                    gapSize = GAP_DP.dp,
                    // Flat at idle, full waves from half load: the busier the laptop, the livelier the ring.
                    amplitude = { p -> (p * 2f).coerceIn(0f, 1f) },
                    wavelength = WAVE_DP.dp,
                    waveSpeed = if (motion) WAVE_DP.dp else 0.dp,
                )
            }
            val morph = remember(from, to) { Morph(from.polygon, to.polygon) }
            Box(
                Modifier
                    .matchParentSize()
                    .padding(if (look.load != null) INSET_DP.dp else 0.dp)
                    .graphicsLayer {
                        rotationZ = turn.value
                        scaleX = scale.value
                        scaleY = scale.value
                    }
                    .drawWithCache {
                        val path = morph.toPath(progress.value.coerceIn(0f, 1f))
                        val fitted = fit(path, size.width, size.height)
                        onDrawBehind { drawPath(fitted, container) }
                    },
            )
        }
        content()
    }
}

/** A Material shape library [shape] as a static badge of [color], with [content] centred on it. */
@Composable
fun ShapeBadge(shape: Silhouette, color: Color, modifier: Modifier = Modifier, rotation: Float = 0f, content: @Composable () -> Unit = {}) {
    val polygon = shape.polygon
    Box(modifier.drawWithCache {
        val path = fit(polygon.toPathUnit(), size.width, size.height)
        onDrawBehind {
            if (rotation != 0f) {
                val m = Matrix().apply {
                    translate(size.width / 2f, size.height / 2f)
                    rotateZ(rotation)
                    translate(-size.width / 2f, -size.height / 2f)
                }
                drawPath(Path().apply { addPath(path); transform(m) }, color)
            } else {
                drawPath(path, color)
            }
        }
    }, contentAlignment = Alignment.Center) { content() }
}

/** A morph between two library shapes at [progress], for components that animate their own state. */
@Composable
fun MorphBadge(from: Silhouette, to: Silhouette, progress: Float, color: Color, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
    val morph = remember(from, to) { Morph(from.polygon, to.polygon) }
    Box(modifier.drawWithCache {
        val path = fit(morph.toPath(progress.coerceIn(0f, 1f)), size.width, size.height)
        onDrawBehind { drawPath(path, color) }
    }, contentAlignment = Alignment.Center) { content() }
}

private fun RoundedPolygon.toPathUnit(): Path = Morph(this, this).toPath(0f)

/** [path] (in the shape library's unit square) scaled to fill [w] x [h], aspect kept and centred. */
private fun fit(path: Path, w: Float, h: Float): Path {
    val b = path.getBounds()
    val s = minOf(w / b.width, h / b.height)
    val m = Matrix().apply {
        translate(w / 2f, h / 2f)
        scale(s, s)
        translate(-b.center.x, -b.center.y)
    }
    return Path().apply {
        addPath(path, Offset.Zero)
        transform(m)
    }
}

/** The shape library's signature morph sequence for loading moments (M3 loading indicator default set). */
val LoadingShapes: List<RoundedPolygon> = listOf(
    MaterialShapes.SoftBurst, MaterialShapes.Cookie9Sided, MaterialShapes.Pentagon, MaterialShapes.Pill,
    MaterialShapes.Sunny, MaterialShapes.Cookie4Sided, MaterialShapes.Oval,
)

private const val FULL = 360f
private const val BEAT = 1.025f
private const val RING_DP = 6
private const val GAP_DP = 6
private const val WAVE_DP = 28
private const val INSET_DP = 22
