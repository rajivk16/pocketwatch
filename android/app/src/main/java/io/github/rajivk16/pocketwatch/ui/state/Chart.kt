package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.HistorySeries
import kotlin.math.ceil
import kotlin.math.floor

/**
 * What a detail chart draws and says: the buckets, the vertical scale ([bottom] to [top]) and the low /
 * average / peak of the window. Percentages keep a fixed 0-100 scale so a quiet hour looks quiet; rates scale
 * from zero to their peak with 10 % headroom; temperatures ([fitted]) span their own range in whole tens, at
 * least 20 degrees tall, since 0 °C would flatten 85-95 °C into a sliver. Pure, so the maths is tested
 * without a screen.
 */
data class Chart(
    val buckets: List<HistorySeries.Bucket?>,
    val top: Double,
    val bottom: Double,
    val low: Double?,
    val average: Double?,
    val peak: Double?,
    val peakIndex: Int?,
) {
    companion object {
        private const val HEADROOM = 1.1
        private const val PERCENT_TOP = 100.0
        private const val FLOOR = 1.0
        private const val STEP = 10.0
        private const val MARGIN = 5.0
        private const val MIN_SPAN = 20.0

        fun of(series: HistorySeries, percent: Boolean, fitted: Boolean = false): Chart {
            val present = series.buckets.withIndex().filter { it.value != null }
            val peakAt = present.maxByOrNull { it.value!!.max }
            val peak = peakAt?.value?.max
            val low = present.minOfOrNull { it.value!!.min }
            val (bottom, top) = when {
                percent -> 0.0 to PERCENT_TOP
                fitted -> fit(low ?: 0.0, peak ?: 0.0)
                else -> 0.0 to ((peak ?: 0.0) * HEADROOM).coerceAtLeast(FLOOR)
            }
            return Chart(
                buckets = series.buckets,
                top = top,
                bottom = bottom,
                low = low,
                average = present.map { it.value!!.mean }.takeIf { it.isNotEmpty() }?.average(),
                peak = peak,
                peakIndex = peakAt?.index,
            )
        }

        /** [low]..[peak] widened by a margin, out to whole tens, at least [MIN_SPAN] tall and never below zero. */
        private fun fit(low: Double, peak: Double): Pair<Double, Double> {
            var bottom = floor((low - MARGIN) / STEP) * STEP
            var top = ceil((peak + MARGIN) / STEP) * STEP
            val short = MIN_SPAN - (top - bottom)
            if (short > 0) {
                bottom -= ceil(short / 2 / STEP) * STEP
                top = bottom + maxOf(MIN_SPAN, top - bottom)
            }
            if (bottom < 0) {
                top -= bottom
                bottom = 0.0
            }
            return bottom to top
        }

        /** The bucket under a finger at [x] on a chart [width] wide with [n] buckets (clamped to the ends). */
        fun indexAt(x: Float, width: Float, n: Int): Int {
            if (n <= 1 || width <= 0f) return 0
            return ((x / width) * n).toInt().coerceIn(0, n - 1)
        }

        /** Seconds between bucket [index] and [nowS] (the newest bucket is the one ending at the series' end). */
        fun agoS(series: HistorySeries, index: Int, nowS: Long): Long {
            val newest = series.buckets.size - 1
            return (newest - index).toLong() * series.bucketS + (nowS - series.endS).coerceAtLeast(0)
        }
    }
}
