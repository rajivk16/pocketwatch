package io.github.rajivk16.pocketwatch.core

/**
 * A fixed-capacity buffer that keeps the newest [capacity] values, oldest first.
 *
 * Thread-safe: every operation holds the buffer's own lock, so a reader on the main thread can take a
 * [snapshot] while the poll thread [add]s.
 */
class RingBuffer<T : Any>(val capacity: Int) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val slots = arrayOfNulls<Any>(capacity)
    private var head = 0 // index of the next write
    private var count = 0
    private val lock = Any()

    /** Number of values held, at most [capacity]. */
    val size: Int get() = synchronized(lock) { count }

    /** Appends [value], dropping the oldest one when full. */
    fun add(value: T) = synchronized(lock) {
        slots[head] = value
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    /** The newest value, or null when empty. */
    fun last(): T? = synchronized(lock) {
        if (count == 0) null else at((head - 1 + capacity) % capacity)
    }

    /** A copy of the values, oldest first. */
    fun snapshot(): List<T> = synchronized(lock) {
        val start = (head - count + capacity) % capacity
        List(count) { at((start + it) % capacity) }
    }

    /** Removes every value. */
    fun clear() = synchronized(lock) {
        slots.fill(null)
        head = 0
        count = 0
    }

    // Only values of type T are ever stored, so the cast is safe.
    @Suppress("UNCHECKED_CAST")
    private fun at(index: Int): T = slots[index] as T
}
