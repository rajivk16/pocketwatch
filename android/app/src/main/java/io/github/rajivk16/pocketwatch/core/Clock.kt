package io.github.rajivk16.pocketwatch.core

/** Time source, injectable so tests can move time by hand. */
interface Clock {
    /** Wall-clock time in milliseconds since the epoch (for "last seen at" displays). */
    fun nowMs(): Long

    /** Monotonic milliseconds for measuring intervals; unaffected by wall-clock changes. */
    fun elapsedMs(): Long

    /** The real clock. */
    object System : Clock {
        override fun nowMs(): Long = java.lang.System.currentTimeMillis()
        override fun elapsedMs(): Long = java.lang.System.nanoTime() / NANOS_PER_MILLI
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}

/** Blocks the calling thread between polls; injectable so tests never really sleep. */
fun interface Sleeper {
    /** Waits up to [ms] milliseconds. May return early (see [WakeableSleeper.wake]). */
    fun sleep(ms: Long)
}

/**
 * A [Sleeper] that another thread can cut short with [wake], for example when the network changes and the
 * poll loop should run at once. A wake that arrives while nobody sleeps is remembered, so the next [sleep]
 * returns immediately instead of missing it.
 */
class WakeableSleeper : Sleeper {
    private val lock = java.util.concurrent.locks.ReentrantLock()
    private val woken = lock.newCondition()
    private var pending = false

    override fun sleep(ms: Long) {
        lock.lock()
        try {
            if (!pending && ms > 0) {
                try {
                    woken.await(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            pending = false
        } finally {
            lock.unlock()
        }
    }

    /** Ends the current or next [sleep] early. Safe from any thread. */
    fun wake() {
        lock.lock()
        try {
            pending = true
            woken.signalAll()
        } finally {
            lock.unlock()
        }
    }
}
