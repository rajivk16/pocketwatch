package io.github.rajivk16.pocketwatch.core

/**
 * "At most once every [intervalMs]": the first call is always due, then one per interval. A clock that goes
 * backwards counts as due, so a wall-clock change cannot stall whatever is paced. Not thread-safe: one caller.
 */
class Pace(private val intervalMs: Long) {
    private var lastMs: Long? = null

    fun due(nowMs: Long): Boolean {
        val last = lastMs
        if (last != null && nowMs >= last && nowMs - last < intervalMs) return false
        lastMs = nowMs
        return true
    }
}
