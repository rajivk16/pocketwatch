package io.github.rajivk16.pocketwatch.widget.kit

import io.github.rajivk16.pocketwatch.theme.Role
import io.github.rajivk16.pocketwatch.theme.Silhouette
import kotlin.math.max
import kotlin.math.min

/** An axis-aligned rectangle in dp, left/top inclusive. */
data class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
    /** Width. */
    val w: Float get() = r - l

    /** Height. */
    val h: Float get() = b - t

    /** Horizontal centre. */
    val cx: Float get() = (l + r) / 2f

    /** Vertical centre. */
    val cy: Float get() = (t + b) / 2f

    /** True when the interiors intersect by more than [slack] in both directions (touching is fine). */
    fun overlaps(o: Box, slack: Float = EPSILON): Boolean =
        l < o.r - slack && o.l < r - slack && t < o.b - slack && o.t < b - slack

    /** True when this lies within `0..w` x `0..h`, give or take [slack]. */
    fun within(w: Float, h: Float, slack: Float = EPSILON): Boolean =
        l >= -slack && t >= -slack && r <= w + slack && b <= h + slack

    /** The smallest box holding both. */
    fun union(o: Box) = Box(min(l, o.l), min(t, o.t), max(r, o.r), max(b, o.b))

    /** Grown by [d] on every side (shrunk when negative). */
    fun expand(d: Float) = Box(l - d, t - d, r + d, b + d)

    /** Shrunk by [d] on every side. */
    fun inset(d: Float) = expand(-d)

    companion object {
        /** Geometry is compared with this tolerance (dp). */
        const val EPSILON = 0.01f

        /** A box from its origin and size. */
        fun of(x: Float, y: Float, w: Float, h: Float) = Box(x, y, x + w, y + h)

        /** A square of side [size] centred on ([cx], [cy]). */
        fun square(cx: Float, cy: Float, size: Float) = Box(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
    }
}

/** A colour as a role of the theme's scheme, at [alpha] (0..1). The painter resolves it. */
data class Tint(val role: Role, val alpha: Float = 1f) {
    /** The same role at [a] times this alpha. */
    fun fade(a: Float) = Tint(role, alpha * a)
}

/** One positioned drawing operation, in dp. Pure data (equality is the change detector), painted by `Painter`. */
sealed interface Prim {
    /** Everything this primitive covers, for layout checks. */
    val bounds: Box
}

/** A filled rectangle with corner [radius] (clamped to half the shorter side, so "full" is `Float.MAX_VALUE`). */
data class Rect(val box: Box, val tint: Tint, val radius: Float = 0f) : Prim {
    override val bounds: Box get() = box
}

/** An outlined rectangle, [width] thick, inside [box]. */
data class Outline(val box: Box, val tint: Tint, val width: Float, val radius: Float = 0f) : Prim {
    override val bounds: Box get() = box
}

/** A shape of the M3 shape library filling [box], turned by [rotation] degrees about its centre. */
data class Shape(val silhouette: Silhouette, val box: Box, val tint: Tint, val rotation: Float = 0f) : Prim {
    override val bounds: Box get() = box
}

/**
 * A ring gauge in the M3 circular progress style: a [track] arc and an active arc of [fraction] (0..1), round caps,
 * a gap between them, starting at 12 o'clock. [wavy] draws the active arc as a wave (M3 wavy progress).
 */
data class Ring(
    val cx: Float,
    val cy: Float,
    val radius: Float,
    val stroke: Float,
    val fraction: Float,
    val tint: Tint,
    val track: Tint,
    val wavy: Boolean = false,
) : Prim {
    override val bounds: Box get() = Box.square(cx, cy, (radius + stroke) * 2f)
}

/**
 * A linear gauge in the M3 linear progress style: rounded active part of [fraction], a gap, the track and its
 * stop dot. [wavy] draws the active part as a wave; [phase] (0..1) shifts the wave along (a reprint moves it).
 */
data class Bar(
    val box: Box,
    val fraction: Float,
    val tint: Tint,
    val track: Tint,
    val wavy: Boolean = false,
    val phase: Float = 0f,
) : Prim {
    override val bounds: Box get() = box
}

/**
 * A sparkline: [values] (0..1, oldest first) as a smooth curve across [box], [stroke] thick, with the area under
 * it filled in [fill] (fading to clear at the bottom) and a dot on the newest value.
 */
class Spark(val box: Box, val values: FloatArray, val tint: Tint, val fill: Tint?, val stroke: Float, val dot: Boolean = true) : Prim {
    override val bounds: Box get() = box

    override fun equals(other: Any?): Boolean = other is Spark && other.box == box && other.tint == tint && other.fill == fill &&
        other.stroke == stroke && other.dot == dot && other.values.contentEquals(values)

    override fun hashCode(): Int = (box.hashCode() * HASH + values.contentHashCode()) * HASH + tint.hashCode()

    override fun toString(): String = "Spark(${values.size} values in $box)"

    private companion object {
        const val HASH = 31
    }
}

/** A straight stroke with round ends. */
data class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val width: Float, val tint: Tint) : Prim {
    override val bounds: Box get() = Box(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2)).expand(width / 2f)
}

/** A Material Symbol (rounded, filled) in [box]. */
data class Icon(val sym: Sym, val box: Box, val tint: Tint) : Prim {
    override val bounds: Box get() = box
}

/**
 * A run of text set on [baseline] from [x], already measured ([width]) and fitted. [ascent] and [descent] are the
 * style's ink extent above and below the baseline (figures and capitals, not accents).
 */
data class Glyphs(
    val text: String,
    val x: Float,
    val baseline: Float,
    val type: Type,
    val tint: Tint,
    val width: Float,
    val ascent: Float,
    val descent: Float,
) : Prim {
    override val bounds: Box get() = Box(x, baseline - ascent, x + width, baseline + descent)
}

/** One designed element (a tile, a numeral, a ring): the unit the layout checks keep apart. */
data class Element(val name: String, val prims: List<Prim>) {
    /** The union of the primitives' bounds. */
    val bounds: Box by lazy { prims.map { it.bounds }.reduceOrNull(Box::union) ?: Box(0f, 0f, 0f, 0f) }

    /** Every text run in this element. */
    val texts: List<Glyphs> get() = prims.filterIsInstance<Glyphs>()
}

/** A tap target the host places over the picture (the Actions widget's buttons). */
data class Target(val index: Int, val box: Box, val description: String)

/**
 * Everything one widget shows at one size: the [card] (its background, with corner [radius]), [elements] in paint
 * order, the [targets] to place over them and a spoken [description].
 */
data class DisplayList(
    val w: Float,
    val h: Float,
    val card: Tint,
    val radius: Float,
    val elements: List<Element>,
    val targets: List<Target>,
    val description: String,
) {
    /** The element called [name], if shown. */
    fun element(name: String): Element? = elements.firstOrNull { it.name == name }

    /** Names of the elements, in paint order. */
    val names: List<String> get() = elements.map { it.name }

    /** True if an element called [name] or starting with "[name]." is shown. */
    fun has(name: String): Boolean = elements.any { it.name == name || it.name.startsWith("$name.") }
}
