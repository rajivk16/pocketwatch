package io.github.rajivk16.pocketwatch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RingBufferTest {
    @Test fun startsEmpty() {
        val b = RingBuffer<Double>(3)
        assertEquals(0, b.size)
        assertNull(b.last())
        assertEquals(emptyList<Double>(), b.snapshot())
    }

    @Test fun keepsInsertionOrderBelowCapacity() {
        val b = RingBuffer<Double>(4)
        b.add(1.0); b.add(2.0)
        assertEquals(listOf(1.0, 2.0), b.snapshot())
        assertEquals(2.0, b.last())
    }

    @Test fun dropsTheOldestWhenFull() {
        val b = RingBuffer<Double>(3)
        for (i in 1..7) b.add(i.toDouble())
        assertEquals(3, b.size)
        assertEquals(listOf(5.0, 6.0, 7.0), b.snapshot())
        assertEquals(7.0, b.last())
    }

    @Test fun clearEmptiesAndKeepsWorking() {
        val b = RingBuffer<Double>(2)
        b.add(1.0); b.add(2.0); b.add(3.0)
        b.clear()
        assertEquals(0, b.size)
        b.add(9.0)
        assertEquals(listOf(9.0), b.snapshot())
    }

    @Test fun snapshotIsACopy() {
        val b = RingBuffer<Double>(2)
        b.add(1.0)
        val snap = b.snapshot()
        b.add(2.0)
        assertEquals(listOf(1.0), snap)
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesZeroCapacity() {
        RingBuffer<Double>(0)
    }

    @Test fun concurrentWritersNeverCorruptIt() {
        val b = RingBuffer<Double>(120)
        val threads = List(4) { t -> Thread { repeat(5_000) { b.add(t.toDouble()) } } }
        threads.forEach(Thread::start)
        repeat(1_000) { assertEquals(true, b.snapshot().size <= 120) }
        threads.forEach(Thread::join)
        assertEquals(120, b.size)
        assertEquals(120, b.snapshot().size)
    }
}
