package io.github.rajivk16.pocketwatch.widget.layout

/**
 * One band of a vertical composition: at least [min] dp tall, growing to [max] when there is room, after a
 * [gap]. When the bands do not all fit, the lowest [priority] goes first (ties: the later band). Leftover space
 * after every band reached its [max] is shared out as extra gap before bands in proportion to their [slack], so a
 * tall widget spreads its content instead of leaving an empty band; [Flow.stack]'s tail slack keeps a footer at
 * the bottom. Bands sharing a [group] are dropped together (both sparklines, never just one).
 */
data class Band(
    val name: String,
    val min: Float,
    val max: Float = min,
    val priority: Int = REQUIRED,
    val gap: Float = 0f,
    val slack: Float = 1f,
    val group: String? = null,
) {
    companion object {
        /** A band that is never dropped. */
        const val REQUIRED = Int.MAX_VALUE
    }
}

/** Where a band landed: [top] and [height] in dp. */
data class Span(val top: Float, val height: Float) {
    /** Bottom edge. */
    val bottom: Float get() = top + height
}

/** The vertical allocator behind every adaptive layout. Pure arithmetic, table-tested. */
object Flow {
    /**
     * Places [bands] between [top] and [bottom]: drops optional bands until the minimums fit, grows bands toward
     * their maximum in proportion to their growth room, then spreads what is left by slack ([tailSlack] is the
     * share kept below the last band). Required bands that still do not fit are squeezed proportionally.
     */
    fun stack(top: Float, bottom: Float, bands: List<Band>, tailSlack: Float = 0f): Map<String, Span> {
        val avail = bottom - top
        val kept = bands.toMutableList()
        fun need() = kept.sumOf { (it.min + it.gap).toDouble() }.toFloat()
        while (need() > avail) {
            val victim = kept.filter { it.priority != Band.REQUIRED }.minByOrNull { it.priority } ?: break
            val last = kept.last { it.priority == victim.priority }
            if (last.group == null) kept.remove(last) else kept.removeAll { it.group == last.group }
        }
        val heights = kept.map { it.min }.toFloatArray()
        val maxes = kept.map { maxOf(it.min, it.max) }
        val over = need() - avail
        if (over > 0) {
            val total = kept.sumOf { it.min.toDouble() }.toFloat().coerceAtLeast(1f)
            for (i in heights.indices) heights[i] = (heights[i] - over * kept[i].min / total).coerceAtLeast(0f)
        }
        var extra = (avail - need()).coerceAtLeast(0f)
        repeat(kept.size) {
            val room = kept.indices.sumOf { (maxes[it] - heights[it]).coerceAtLeast(0f).toDouble() }.toFloat()
            if (room <= 0f || extra <= 0f) return@repeat
            val share = minOf(1f, extra / room)
            var used = 0f
            for (i in heights.indices) {
                val grow = (maxes[i] - heights[i]).coerceAtLeast(0f) * share
                heights[i] += grow
                used += grow
            }
            extra -= used
        }
        val slackTotal = kept.sumOf { it.slack.toDouble() }.toFloat() + tailSlack
        val out = LinkedHashMap<String, Span>()
        var y = top
        kept.forEachIndexed { i, b ->
            y += b.gap + if (slackTotal > 0f) extra * b.slack / slackTotal else 0f
            out[b.name] = Span(y, heights[i])
            y += heights[i]
        }
        return out
    }
}
