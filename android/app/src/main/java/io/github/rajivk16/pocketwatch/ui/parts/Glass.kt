package io.github.rajivk16.pocketwatch.ui.parts

import android.os.Build
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.roundToInt
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** One destination of the [GlassNav]: its label and its two symbols (outlined, and filled when selected). */
data class NavEntry(val label: String, @param:DrawableRes val outline: Int, @param:DrawableRes val filled: Int)

/** Where the glass pill floats, in its parent's coordinates (set by [GlassNav], read by [glassBackdrop]). */
class GlassState {
    /** The pill's bounds, or null before it is placed. */
    var bounds by mutableStateOf<Rect?>(null)
}

/**
 * Draws this node's content, then frosts the part of it under the glass pill: a second rendering of the content,
 * cropped to the pill (with a margin so the blur samples its surroundings), blurred and clipped to the pill's shape.
 * The pill itself then only lays its tint and rim on top. Without blur (before Android 12) it draws the content only.
 */
fun Modifier.glassBackdrop(state: GlassState, layer: GraphicsLayer, blurPx: Float, ground: Color): Modifier = drawWithContent {
    drawContent()
    val r = state.bounds ?: return@drawWithContent
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || r.isEmpty) return@drawWithContent
    val m = blurPx * 2f
    val origin = IntOffset((r.left - m).toInt(), (r.top - m).toInt())
    layer.renderEffect = BlurEffect(blurPx, blurPx, TileMode.Decal)
    layer.topLeft = origin
    layer.record(IntSize((r.width + m * 2).toInt(), (r.height + m * 2).toInt())) {
        translate(-origin.x.toFloat(), -origin.y.toFloat()) { this@drawWithContent.drawContent() }
    }
    val pill = Path().apply { addRoundRect(RoundRect(r, CornerRadius(r.height / 2f))) }
    // The content has no ground of its own (the scaffold paints the surface): lay it first, so the sharp content
    // under the pill is covered and only the frosted copy shows.
    clipPath(pill) {
        drawRect(ground)
        drawLayer(layer)
    }
}

/**
 * The app's navigation as a floating frosted pill (DESIGN "Glass pill"), in the M3 Expressive floating toolbar
 * idiom: a full-round container that floats over the content instead of a bar across the screen.
 *
 * - Glass: the content behind blurred (Android 12 and up, drawn by [glassBackdrop]) under a surface-container-high
 *   tint that stays mostly opaque, so the pill and its symbols always read (contrast comes from M3's colour pairs,
 *   not from what happens to scroll behind); an outline-variant edge with light on its top, and a soft shadow.
 * - Items: the selected destination shows its filled symbol and label in a primary indicator (on primary: 4.5:1 or
 *   more by M3's pairing); the others show their outlined symbol in on-surface. Every item is a 48 dp target.
 * - The indicator floats inside the pill with an even 10 dp gap on every side (its corners concentric with the
 *   pill's), never touching the edge. Widths change on the spatial spring.
 * - The indicator moves like liquid: its leading edge springs ahead (fast spatial) and its trailing edge follows
 *   (default spatial), so it stretches across and settles. Pressing an item squeezes it a little.
 *
 * Design decisions (not in M3): 64 dp tall, 44 dp indicator, 10 dp gap, 16 dp blur, tint at 86% (97% without blur).
 */
@Composable
fun GlassNav(entries: List<NavEntry>, selected: Int, onSelect: (Int) -> Unit, glass: GlassState, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val blur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val dark = cs.surface.luminance() < DARK_LUMINANCE
    val tint = cs.surfaceContainerHigh.copy(alpha = if (blur) TINT_ALPHA else TINT_ALPHA_SOLID)
    val rim = Color.White
    val edge = cs.outlineVariant
    Box(
        modifier
            .onPlaced { glass.bounds = Rect(it.positionInParent(), Size(it.size.width.toFloat(), it.size.height.toFloat())) }
            .shadow(SHADOW, CircleShape, ambientColor = Color.Black.copy(alpha = SHADOW_ALPHA), spotColor = Color.Black.copy(alpha = SHADOW_ALPHA))
            .clip(CircleShape),
    ) {
        // The frost itself is drawn by the content under the pill (glassBackdrop); the pill lays tint and rim on it.
        Box(
            Modifier
                .matchParentSize()
                .drawBehind {
                    drawRect(tint)
                    // A sheen on the upper half: light falling on a curved glass edge.
                    drawRect(Brush.verticalGradient(listOf(rim.copy(alpha = if (dark) SHEEN_DARK else SHEEN_LIGHT), Color.Transparent), endY = size.height * 0.55f))
                }
                // The edge: outline variant all round (the pill's boundary in any theme), light on its top.
                .border(RIM, edge, CircleShape)
                .border(RIM, Brush.verticalGradient(listOf(rim.copy(alpha = if (dark) RIM_TOP_DARK else RIM_TOP_LIGHT), Color.Transparent), endY = RIM_FADE), CircleShape),
        )
        Items(entries, selected, onSelect)
    }
}

/**
 * Where each item sits, written by the items' layout and read by the indicator's draw in the same frame. [version]
 * is bumped on every placement so the draw reads fresh numbers; nothing here causes a recomposition.
 */
private class Track(n: Int) {
    val x = FloatArray(n)
    val w = FloatArray(n)
    var version by mutableIntStateOf(0)

    /** The left edge at a fractional index (between two items while the indicator travels). */
    fun left(p: Float): Float = at(p) { x[it] }

    /** The right edge at a fractional index. */
    fun right(p: Float): Float = at(p) { x[it] + w[it] }

    private inline fun at(p: Float, edge: (Int) -> Float): Float {
        if (x.size == 1) return edge(0)
        val c = p.coerceIn(0f, (x.size - 1).toFloat())
        val i = c.toInt().coerceIn(0, x.size - 2)
        val f = c - i
        return edge(i) + (edge(i + 1) - edge(i)) * f
    }
}

/**
 * The items and the indicator, built so a switch costs no recomposition (Compose phases: composition once, then
 * layout and draw per frame):
 * - each item's opening (0 = symbol only, 1 = symbol and label) is one animated value, read only while measuring;
 * - the indicator is drawn from two animated positions in index space, read only while drawing, over the items'
 *   measured places. The leading edge travels on M3's fast spatial spring, the trailing edge on a softer spring
 *   (design decision: damping 0.8, stiffness 500), so the indicator stretches toward the new item and settles in
 *   about a third of a second, always exactly on the items it spans.
 */
@Composable
private fun Items(entries: List<NavEntry>, selected: Int, onSelect: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val n = entries.size
    val track = remember(n) { Track(n) }
    val motion = animationsOn()
    val opening = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val opens = List(n) { i -> animateFloatAsState(if (i == selected) 1f else 0f, if (motion) opening else snap(), label = "nav.open$i") }
    val lead = remember { Animatable(selected.toFloat()) }
    val trail = remember { Animatable(selected.toFloat()) }
    val leadSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(selected) {
        val to = selected.toFloat()
        if (!motion) {
            lead.snapTo(to)
            trail.snapTo(to)
            return@LaunchedEffect
        }
        launch { lead.animateTo(to, leadSpec) }
        trail.animateTo(to, TRAIL)
    }
    val indicator = cs.primary
    // The open item always takes the longest label's width: the pill never resizes as you switch, the indicator is the
    // same size on every destination, and only the symbols glide.
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val slot = remember(entries, style) { entries.maxOf { measurer.measure(it.label, style, maxLines = 1).size.width } }
    Layout(
        content = {
            entries.forEachIndexed { i, e -> Item(e, i == selected, { onSelect(i) }, opens[i]::value, slot) }
        },
        modifier = Modifier
            .selectableGroup()
            .padding(horizontal = PAD_H, vertical = PAD_V)
            .drawBehind {
                track.version // read: redraw after every placement
                val a = minOf(lead.value, trail.value)
                val b = maxOf(lead.value, trail.value)
                val h = INDICATOR_H.toPx()
                val inset = (ITEM_H.toPx() - h) / 2f
                val l = track.left(a) + inset
                val r = track.right(b) - inset
                if (r > l) drawRoundRect(indicator, Offset(l, (size.height - h) / 2f), Size(r - l, h), CornerRadius(h / 2f))
            },
    ) { measurables, constraints ->
        val gap = GAP.roundToPx()
        val placeables = measurables.map { it.measure(Constraints(maxHeight = constraints.maxHeight)) }
        val width = placeables.sumOf { it.width } + gap * (placeables.size - 1).coerceAtLeast(0)
        val height = placeables.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            var x = 0
            placeables.forEachIndexed { i, pl ->
                pl.place(x, (height - pl.height) / 2)
                track.x[i] = x.toFloat()
                track.w[i] = pl.width.toFloat()
                x += pl.width + gap
            }
            track.version++
        }
    }
}

/**
 * One destination: its symbol and label, the label opening by [open] (read while measuring, so opening is layout
 * work, not recomposition). The whole item is a 48 dp target with the tab role; the label always stays in the
 * semantics, so a screen reader names every destination. Press feedback is a squeeze, drawn as a layer.
 */
@Composable
private fun Item(e: NavEntry, selected: Boolean, onClick: () -> Unit, open: () -> Float, slot: Int) {
    val cs = MaterialTheme.colorScheme
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Color>()
    val fg by animateColorAsState(if (selected) cs.onPrimary else cs.onSurface, effects, label = "nav.fg")
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val squeeze by animateFloatAsState(if (pressed) PRESSED else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "nav.press")
    Layout(
        content = {
            Sym(if (selected) e.filled else e.outline, tint = fg, size = ICON)
            Text(e.label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1, modifier = Modifier.graphicsLayer { alpha = open().coerceIn(0f, 1f) })
        },
        modifier = Modifier
            .graphicsLayer { scaleX = squeeze; scaleY = squeeze }
            .clipToBounds()
            .selectable(selected, interactionSource = press, indication = null, role = Role.Tab, onClick = onClick),
    ) { measurables, _ ->
        val icon = measurables[0].measure(Constraints())
        val label = measurables[1].measure(Constraints())
        val f = open().coerceAtLeast(0f)
        val pad = (PAD_ICON.toPx() + (PAD_OPEN.toPx() - PAD_ICON.toPx()) * f.coerceAtMost(1f))
        val labelGap = LABEL_GAP.toPx()
        val w = (pad * 2 + icon.width + (labelGap + maxOf(slot, label.width)) * f).roundToInt().coerceAtLeast(ITEM_H.roundToPx())
        val h = ITEM_H.roundToPx()
        layout(w, h) {
            // The content stays centred in the item at every step of the opening.
            val content = icon.width + (labelGap + label.width) * f
            val x0 = ((w - content) / 2f).roundToInt()
            icon.place(x0, (h - icon.height) / 2)
            label.place((x0 + icon.width + labelGap).roundToInt(), (h - label.height) / 2)
        }
    }
}

private val ITEM_H = 48.dp
private val INDICATOR_H = 44.dp
private val PAD_V = 8.dp
private val PAD_H = 8.dp
private val GAP = 4.dp
private val ICON = 24.dp
private val PAD_ICON = 12.dp
private val PAD_OPEN = 20.dp
private val LABEL_GAP = 8.dp
private val TRAIL = spring<Float>(dampingRatio = 0.8f, stiffness = 500f)
/** The frost's blur radius. */
val GLASS_BLUR = 16.dp
private val RIM = 1.dp
private val SHADOW = 18.dp
private const val SHADOW_ALPHA = 0.35f
private const val TINT_ALPHA = 0.86f
private const val TINT_ALPHA_SOLID = 0.97f
private const val RIM_FADE = 40f
private const val SHEEN_DARK = 0.10f
private const val SHEEN_LIGHT = 0.35f
private const val RIM_TOP_DARK = 0.28f
private const val RIM_TOP_LIGHT = 0.9f
private const val PRESSED = 0.9f
private const val DARK_LUMINANCE = 0.4f
