package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.widget.layout.Frame
import io.github.rajivk16.pocketwatch.widget.layout.Kind
import kotlin.math.roundToInt

/** The Widgets tab's filter (v4): every widget, or only those of one footprint. */
enum class Shelf {
    /** All eight. */
    ALL,

    /** Two cells wide: Pulse, Claude, Network, Power. */
    SMALL,

    /** Four wide, two tall: Vitals, Sessions, Actions. */
    WIDE,

    /** Four wide, three or more tall: Vitals XL. */
    LARGE,
}

/** Pure filtering and captions for the gallery. */
object Shelves {
    private const val SMALL_MAX_W = 200f
    private const val WIDE_MAX_H = 250f
    private const val CELL_W = 90f
    private const val CELL_H = 95f

    /** The footprint of a widget previewed at [f]. */
    fun of(f: Frame): Shelf = when {
        f.w <= SMALL_MAX_W -> Shelf.SMALL
        f.h <= WIDE_MAX_H -> Shelf.WIDE
        else -> Shelf.LARGE
    }

    /** True when [kind] belongs on [shelf]. */
    fun shows(shelf: Shelf, kind: Kind): Boolean = shelf == Shelf.ALL || of(kind.preview) == shelf

    /** How many of [kinds] each shelf holds, in shelf order. */
    fun counts(kinds: List<Kind>): Map<Shelf, Int> = Shelf.entries.associateWith { s -> kinds.count { shows(s, it) } }

    /** Launcher cells for a preview size, "4 x 2" style: columns and rows, at least one each. */
    fun cells(f: Frame): Pair<Int, Int> =
        (f.w / CELL_W).roundToInt().coerceAtLeast(1) to (f.h / CELL_H).roundToInt().coerceAtLeast(1)
}
