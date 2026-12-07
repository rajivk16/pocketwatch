package io.github.rajivk16.pocketwatch.core

/** Bounds for values that arrive from the network, so a misbehaving peer can never break a layout. */
object Untrusted {
    /** [raw] without control characters, trimmed and cut to [maxChars]; null input gives [fallback]. */
    fun text(raw: String?, maxChars: Int, fallback: String = ""): String {
        if (raw == null) return fallback
        val clean = buildString(minOf(raw.length, maxChars)) {
            for (ch in raw) if (!ch.isISOControl() && ch != ' ' && ch != ' ') append(ch)
        }.trim()
        return clean.take(maxChars).trimEnd()
    }

    /** A finite [value] clamped to [min]..[max], or null when absent. */
    fun clamp(value: Double?, min: Double, max: Double): Double? = value?.coerceIn(min, max)

    /** A whole number clamped to [min]..[max], or null when absent. Fractions are truncated. */
    fun clampInt(value: Double?, min: Int, max: Int): Int? = value?.coerceIn(min.toDouble(), max.toDouble())?.toInt()

    /** A whole number clamped to [min]..[max], or null when absent. Fractions are truncated. */
    fun clampLong(value: Double?, min: Long, max: Long): Long? =
        value?.coerceIn(min.toDouble(), max.toDouble())?.toLong()
}
