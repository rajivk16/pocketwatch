package io.github.rajivk16.pocketwatch.ui.parts

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.rajivk16.pocketwatch.ui.Copy
import kotlinx.coroutines.launch
import io.github.rajivk16.pocketwatch.ui.state.Status
import io.github.rajivk16.pocketwatch.ui.state.StatusKind
import kotlin.math.roundToInt

/** A Material Symbol (rounded, filled) from the app's `sym_*` drawables. */
@Composable
fun Sym(@DrawableRes id: Int, modifier: Modifier = Modifier, tint: Color = Color.Unspecified, size: Dp = 24.dp, description: String? = null) {
    Icon(painterResource(id), description, modifier.size(size), tint = if (tint == Color.Unspecified) androidx.compose.material3.LocalContentColor.current else tint)
}

/**
 * The status chip every screen wears: a pill in the container that fits the status (accent while live, error for
 * trouble, secondary otherwise) with a dot that breathes while live.
 */
@Composable
fun StatusChip(status: Status, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = when {
        status.kind == StatusKind.LIVE -> cs.primaryContainer to cs.onPrimaryContainer
        status.alarm -> cs.errorContainer to cs.onErrorContainer
        else -> cs.secondaryContainer to cs.onSecondaryContainer
    }
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    val bgA by animateColorAsState(bg, effects, label = "chip.bg")
    val fgA by animateColorAsState(fg, effects, label = "chip.fg")
    val spoken = Copy.spokenStatus(ctx, status)
    Row(
        modifier
            .clip(CircleShape)
            .background(bgA)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (status.kind == StatusKind.LIVE) {
            val breathe = if (animationsOn()) {
                val t = rememberInfiniteTransition(label = "chip.dot")
                t.animateFloat(1f, 0.45f, infiniteRepeatable(tween(BREATHE_MS), RepeatMode.Reverse), label = "dot").value
            } else 1f
            Box(Modifier.size(8.dp).graphicsLayer { alpha = breathe }.clip(CircleShape).background(cs.primary))
            Spacer(Modifier.width(8.dp))
        }
        Text(Copy.stamp(ctx, status), style = MaterialTheme.typography.labelLargeEmphasized, color = fgA, maxLines = 1)
    }
}

/**
 * A sparkline: [values] (0..1, oldest first) as a smooth curve with a fading fill and a dot on the newest value.
 */
@Composable
fun Sparkline(values: List<Float>, color: Color, modifier: Modifier = Modifier, fill: Boolean = true, second: List<Float>? = null, secondColor: Color = color) {
    Canvas(modifier) {
        fun curve(v: List<Float>): Path? {
            if (v.size < 2) return null
            val stroke = 2.5.dp.toPx()
            val dx = (size.width - stroke * 2) / (v.size - 1)
            fun x(i: Int) = stroke + dx * i.coerceIn(0, v.size - 1)
            fun y(i: Int) = size.height - stroke - (size.height - stroke * 2) * v[i.coerceIn(0, v.size - 1)].coerceIn(0f, 1f)
            return Path().apply {
                moveTo(x(0), y(0))
                for (i in 0 until v.size - 1) {
                    cubicTo(
                        x(i) + (x(i + 1) - x(i - 1)) / SMOOTH, y(i) + (y(i + 1) - y(i - 1)) / SMOOTH,
                        x(i + 1) - (x(i + 2) - x(i)) / SMOOTH, y(i + 1) - (y(i + 2) - y(i)) / SMOOTH,
                        x(i + 1), y(i + 1),
                    )
                }
            }
        }
        val w = 2.5.dp.toPx()
        curve(values)?.let { p ->
            if (fill) {
                val area = Path().apply {
                    addPath(p)
                    lineTo(size.width - w, size.height)
                    lineTo(w, size.height)
                    close()
                }
                drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = FILL_ALPHA), color.copy(alpha = 0f))))
            }
            drawPath(p, color, style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            val last = values.last().coerceIn(0f, 1f)
            drawCircle(color, w * DOT, Offset(size.width - w, size.height - w - (size.height - w * 2) * last))
        }
        second?.let { s -> curve(s)?.let { drawPath(it, secondColor, style = Stroke(w * 0.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
    }
}

/** Percent history to sparkline values. */
fun List<Double>.unit(scale: Double = 100.0, window: Int = 60): List<Float> =
    takeLast(window).filter { it.isFinite() }.map { (it / scale).toFloat().coerceIn(0f, 1f) }

/**
 * A figure that counts to [value] on the fast spatial spring (DESIGN: numbers count) and prints as [format] gives
 * it; null prints [missing]. With animations off it shows the value at once.
 */
@Composable
fun CountingFigure(value: Double?, style: TextStyle, color: Color, modifier: Modifier = Modifier, missing: String = "–", format: (Double) -> String = { it.roundToInt().toString() }) {
    val anim = remember { Animatable((value ?: 0.0).toFloat()) }
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(value) {
        val v = value?.toFloat() ?: return@LaunchedEffect
        if (animationsOn()) anim.animateTo(v, spec) else anim.snapTo(v)
    }
    Text(if (value == null) missing else format(anim.value.toDouble()), style = style, color = color, modifier = modifier, maxLines = 1)
}

/** A section's title (DESIGN "One surface"): M3 title large in the accent, a quiet note at the right. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f).semantics { heading() })
        trailing()
    }
}

/**
 * A load as M3's linear wavy progress indicator (DESIGN "Wavy means working"): flat while the reading is calm, the
 * wave rising in as it passes half, and still when animations are off. [working] overrides the ramp for readings
 * that are not activity (a full disk is flat; a charging battery always waves). [height] is the stroke.
 */
@Composable
fun LoadBar(fraction: Float, color: Color, track: Color, modifier: Modifier = Modifier, height: Dp = 8.dp, working: Boolean? = null) {
    val f = fraction.coerceIn(0f, 1f)
    val motion = motionOn()
    val stroke = with(LocalDensity.current) { Stroke(height.toPx(), cap = StrokeCap.Round) }
    LinearWavyProgressIndicator(
        progress = { f },
        modifier = modifier.fillMaxWidth().height(height * WAVE_ROOM),
        color = color,
        trackColor = track,
        stroke = stroke,
        trackStroke = stroke,
        amplitude = { p -> working?.let { if (it) 1f else 0f } ?: ((p - BUSY_FROM) / BUSY_RAMP).coerceIn(0f, 1f) },
        waveSpeed = if (motion) WaveDefaults.speed else 0.dp,
    )
}

/**
 * Reveals [content] once, [index] steps after the screen first shows it: a fade on the effects spring and a short
 * rise on the spatial spring (design decision: 50 ms steps, 24 dp rise). Items already revealed in [seen] (keyed by
 * [key]) show at once, so scrolling back never replays it; with animations off nothing moves.
 */
@Composable
fun Reveal(key: String, index: Int, seen: MutableSet<String>, content: @Composable () -> Unit) {
    val first = remember(key) { key !in seen && animationsOn() }
    val alpha = remember(key) { Animatable(if (first) 0f else 1f) }
    val rise = remember(key) { Animatable(if (first) 1f else 0f) }
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val move = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    LaunchedEffect(key) {
        seen += key
        if (!first) return@LaunchedEffect
        kotlinx.coroutines.delay(index * REVEAL_STEP_MS)
        launch { alpha.animateTo(1f, fade) }
        rise.animateTo(0f, move)
    }
    val risePx = with(LocalDensity.current) { REVEAL_RISE.toPx() }
    Box(Modifier.graphicsLayer { this.alpha = alpha.value; translationY = rise.value * risePx }) { content() }
}

/** One ledger row: a label at the left, the value at the right in the figure voice (a table, as on paper). */
@Composable
fun LedgerRow(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = MaterialTheme.colorScheme.onSurface, note: String? = null) {
    Row(modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.width(16.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = valueColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private object WaveDefaults {
    val speed = 6.dp
}

private const val BUSY_FROM = 0.4f
private const val BUSY_RAMP = 0.2f
private const val WAVE_ROOM = 1.75f
private const val REVEAL_STEP_MS = 50L
private val REVEAL_RISE = 24.dp

/**
 * A contained group (M3 containment): a surface container card with extra-large corners and 20 dp padding.
 * [emphasis] lifts it to the high container for the screen's most important group.
 */
@Composable
fun Panel(modifier: Modifier = Modifier, emphasis: Boolean = false, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (emphasis) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/**
 * One row of an M3 segmented list: grouped items share a container, the first and last round their outer corners
 * (28 dp), the inner corners stay small (4 dp), 2 dp apart.
 */
@Composable
fun Segment(index: Int, count: Int, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable () -> Unit) {
    val big = 24.dp
    val small = 4.dp
    val shape = RoundedCornerShape(
        topStart = if (index == 0) big else small, topEnd = if (index == 0) big else small,
        bottomStart = if (index == count - 1) big else small, bottomEnd = if (index == count - 1) big else small,
    )
    Surface(modifier.fillMaxWidth(), shape = shape, color = color) { content() }
}

/** A label above a value, for fact grids. */
@Composable
fun Fact(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = valueColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val SMOOTH = 6f
private const val FILL_ALPHA = 0.28f
private const val DOT = 1.4f
private const val BREATHE_MS = 1100
