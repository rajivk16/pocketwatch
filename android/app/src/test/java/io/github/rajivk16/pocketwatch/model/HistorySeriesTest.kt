package io.github.rajivk16.pocketwatch.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySeriesTest {
    @Test fun parsesBucketsAndGaps() {
        val h = HistorySeries.parse("""{"bucket_s":60,"end":1000020,"series":{"cpu":[[1,2.5,4],null,[3,3,3]]}}""", "cpu")!!
        assertEquals(60, h.bucketS)
        assertEquals(1_000_020L, h.endS)
        assertEquals(listOf(HistorySeries.Bucket(1.0, 2.5, 4.0), null, HistorySeries.Bucket(3.0, 3.0, 3.0)), h.buckets)
        assertTrue(!h.fromPhone)
    }

    @Test fun aFullDayParses() {
        val day = (1..1440).joinToString(",") { "[12345.6,23456.7,34567.8]" }
        val h = HistorySeries.parse("""{"bucket_s":60,"end":1,"series":{"net_down":[$day]}}""", "net_down")
        assertEquals(1440, h!!.buckets.size)
    }

    @Test fun garbageIsNull() {
        assertNull(HistorySeries.parse("{", "cpu"))
        assertNull(HistorySeries.parse("""{"bucket_s":60,"end":1,"series":{}}""", "cpu"))
        assertNull(HistorySeries.parse("""{"bucket_s":0,"end":1,"series":{"cpu":[]}}""", "cpu"))
    }

    @Test fun badBucketsBecomeGapsNotNumbers() {
        val h = HistorySeries.parse("""{"bucket_s":60,"end":1,"series":{"cpu":[[1,2],["a",1,2],[5,4,3],[1,2,3]]}}""", "cpu")!!
        assertEquals(listOf(null, null, null, HistorySeries.Bucket(1.0, 2.0, 3.0)), h.buckets)
    }

    @Test fun fromPhoneBufferAtOneSecond() {
        val h = HistorySeries.fromBuffer(listOf(1.0, 2.0, 3.0), nowMs = 10_000)
        assertTrue(h.fromPhone)
        assertEquals(1, h.bucketS)
        assertEquals(listOf(1.0, 2.0, 3.0), h.buckets.map { it!!.mean })
    }
}
