package io.github.rajivk16.pocketwatch.model

import io.github.rajivk16.pocketwatch.core.Json
import io.github.rajivk16.pocketwatch.core.JsonReader

/**
 * One reading over time for a detail screen: `GET /history` buckets (min, mean, max per minute) from the
 * laptop, or the phone's own one-second buffer when the agent keeps no history ([fromPhone]). Oldest first;
 * a null bucket is a gap (the laptop slept). Parsing is bounded like [StatsParser]: at most [MAX_BUCKETS],
 * finite numbers only, a malformed bucket becomes a gap rather than a believable number.
 */
data class HistorySeries(val bucketS: Int, val endS: Long, val buckets: List<Bucket?>, val fromPhone: Boolean = false) {
    data class Bucket(val min: Double, val mean: Double, val max: Double)

    companion object {
        const val MAX_BUCKETS = 1440
        private const val MAX_BUCKET_S = 3600.0
        private val LIMITS = JsonReader.Limits(maxItems = MAX_BUCKETS)

        fun parse(body: String, series: String): HistorySeries? {
            val o = JsonReader.parseObject(body, LIMITS) ?: return null
            val bucketS = o.num("bucket_s")?.takeIf { it >= 1 && it <= MAX_BUCKET_S }?.toInt() ?: return null
            val end = o.num("end")?.takeIf { it.isFinite() && it >= 0 }?.toLong() ?: return null
            val items = o.obj("series")?.arr(series)?.items ?: return null
            return HistorySeries(bucketS, end, items.take(MAX_BUCKETS).map(::bucket))
        }

        private fun bucket(j: Json): Bucket? {
            val nums = (j as? Json.Arr)?.items?.map { (it as? Json.Num)?.value } ?: return null
            if (nums.size != 3 || nums.any { it == null || !it.isFinite() }) return null
            val (lo, mean, hi) = nums.map { it!! }
            return if (lo <= mean && mean <= hi) Bucket(lo, mean, hi) else null
        }

        /** The phone's own samples (one per live poll, about a second apart), as a series. */
        fun fromBuffer(samples: List<Double>, nowMs: Long): HistorySeries =
            HistorySeries(1, nowMs / 1000, samples.map { Bucket(it, it, it) }, fromPhone = true)
    }
}
