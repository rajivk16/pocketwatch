package io.github.rajivk16.pocketwatch.ui.state

import io.github.rajivk16.pocketwatch.model.HistorySeries
import io.github.rajivk16.pocketwatch.model.HistorySeries.Bucket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChartTest {
    private val series = HistorySeries(60, 6_000, listOf(Bucket(10.0, 20.0, 30.0), null, Bucket(40.0, 50.0, 90.0), Bucket(5.0, 6.0, 7.0)))

    @Test fun summaryIgnoresGaps() {
        val c = Chart.of(series, percent = true)
        assertEquals(5.0, c.low!!, 0.0)
        assertEquals(25.3, c.average!!, 0.05) // mean of the bucket means 20, 50, 6
        assertEquals(90.0, c.peak!!, 0.0)
        assertEquals(2, c.peakIndex)
    }

    @Test fun percentagesUseAFixedScale() = assertEquals(100.0, Chart.of(series, percent = true).top, 0.0)

    @Test fun othersScaleToTheirPeakWithHeadroom() = assertEquals(99.0, Chart.of(series, percent = false).top, 0.0001)

    @Test fun ratesAndPercentagesStartAtZero() {
        assertEquals(0.0, Chart.of(series, percent = true).bottom, 0.0)
        assertEquals(0.0, Chart.of(series, percent = false).bottom, 0.0)
    }

    @Test fun temperaturesFitTheirRangeInWholeTens() {
        val hot = HistorySeries(60, 6_000, listOf(Bucket(85.0, 90.0, 95.0), Bucket(86.0, 88.0, 91.0)))
        val c = Chart.of(hot, percent = false, fitted = true)
        assertEquals(80.0, c.bottom, 0.0) // 85 less a 5 degree margin, down to a ten
        assertEquals(100.0, c.top, 0.0)   // 95 plus the margin, up to a ten
    }

    @Test fun aSteadyTemperatureStillGetsAReadableSpan() {
        val flat = HistorySeries(60, 6_000, listOf(Bucket(50.0, 50.0, 50.0)))
        val c = Chart.of(flat, percent = false, fitted = true)
        assertEquals(40.0, c.bottom, 0.0)
        assertEquals(60.0, c.top, 0.0)    // at least 20 degrees tall, so a flat line sits mid-chart
    }

    @Test fun aFittedScaleNeverGoesBelowZero() =
        assertEquals(0.0, Chart.of(HistorySeries(60, 6_000, listOf(Bucket(2.0, 3.0, 4.0))), percent = false, fitted = true).bottom, 0.0)

    @Test fun anEmptyFittedChartStillHasAScale() {
        val c = Chart.of(HistorySeries(60, 0, listOf(null)), percent = false, fitted = true)
        assert(c.top > c.bottom)
    }

    @Test fun emptySeriesHasNoSummary() {
        val c = Chart.of(HistorySeries(60, 0, listOf(null, null)), percent = false)
        assertNull(c.peak)
        assertNull(c.peakIndex)
    }

    @Test fun fingerToBucket() {
        assertEquals(0, Chart.indexAt(0f, 400f, 4))
        assertEquals(3, Chart.indexAt(399f, 400f, 4))
        assertEquals(1, Chart.indexAt(120f, 400f, 4))
        assertEquals(3, Chart.indexAt(900f, 400f, 4)) // past the edge stays on the last bucket
        assertEquals(0, Chart.indexAt(-5f, 400f, 4))
    }

    @Test fun howLongAgoABucketWas() {
        // The newest bucket ends at `end`; each older one is bucketS further back.
        assertEquals(0L, Chart.agoS(series, 3, nowS = 6_000))
        assertEquals(180L, Chart.agoS(series, 0, nowS = 6_000))
        assertEquals(190L, Chart.agoS(series, 0, nowS = 6_010))
    }
}
