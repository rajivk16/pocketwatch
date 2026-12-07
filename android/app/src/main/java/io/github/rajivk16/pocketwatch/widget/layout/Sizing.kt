package io.github.rajivk16.pocketwatch.widget.layout

import kotlin.math.sqrt

/**
 * Which size to print at, and at what pixel density, given what the launcher reports. Pure, so it is tested
 * without a launcher.
 */
object Sizing {
    /** The smallest frame ever printed (a launcher may briefly report zero). */
    const val MIN_SIDE = 40f

    /**
     * The frame for the current orientation. [sizes] is the launcher's exact size list (API 31+), possibly empty;
     * otherwise the portrait frame is (min width, max height) and the landscape one (max width, min height), as
     * `AppWidgetManager` documents its option bundle.
     */
    fun pick(sizes: List<Frame>, minW: Float, minH: Float, maxW: Float, maxH: Float, portrait: Boolean): Frame {
        val f = when {
            sizes.isNotEmpty() && portrait -> sizes.minBy { it.w / it.h.coerceAtLeast(1f) }
            sizes.isNotEmpty() -> sizes.maxBy { it.w / it.h.coerceAtLeast(1f) }
            portrait -> Frame(minW, maxH)
            else -> Frame(maxW, minH)
        }
        return Frame(f.w.coerceAtLeast(MIN_SIDE), f.h.coerceAtLeast(MIN_SIDE))
    }

    /**
     * The density to render [frame] at: the screen's [density], lowered just enough to keep the bitmap within
     * [maxPixels] (RemoteViews refuses bitmaps above its memory limit). Never below [MIN_DENSITY].
     */
    fun density(frame: Frame, density: Float, maxPixels: Long): Float {
        val pixels = frame.w * density * frame.h * density
        if (pixels <= maxPixels) return density
        return (density * sqrt(maxPixels / pixels)).coerceAtLeast(MIN_DENSITY)
    }

    /**
     * The pixel budget for one widget bitmap on a screen of [screenW] x [screenH] pixels: RemoteViews allows
     * 1.5 screens of ARGB memory per update; a widget keeps to a third of that so previews and the system
     * have headroom, and to [MAX_PIXELS] in any case.
     */
    fun budget(screenW: Int, screenH: Int): Long =
        minOf(MAX_PIXELS, (screenW.toLong() * screenH * SCREENS_ALLOWED / SHARE).toLong())

    /** Absolute ceiling on one widget bitmap (4 MB of ARGB). */
    const val MAX_PIXELS = 1_000_000L

    /** Never render blurrier than this many pixels per dp. */
    const val MIN_DENSITY = 1f

    private const val SCREENS_ALLOWED = 1.5
    private const val SHARE = 3
}
