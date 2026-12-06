package com.kirbyletsgo.snesduo.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PcmCarryTest {
    /** A sink that accepts at most [limit] samples per call (or returns [error]) and records what it got. */
    private class Sink(var limit: Int = Int.MAX_VALUE, var error: Int? = null) {
        val got = mutableListOf<Short>()

        fun write(data: ShortArray, offset: Int, length: Int): Int {
            error?.let { return it }
            val n = minOf(length, limit)
            for (i in 0 until n) got += data[offset + i]
            return n
        }
    }

    private fun samples(vararg values: Int) = ShortArray(values.size) { values[it].toShort() }

    @Test fun `everything accepted leaves nothing carried`() {
        val carry = PcmCarry(8)
        val sink = Sink()
        assertEquals(4, carry.write(samples(1, 2, 3, 4), 4, sink::write))
        assertEquals(0, carry.pending)
        assertEquals(listOf<Short>(1, 2, 3, 4), sink.got)
    }

    @Test fun `a partial write carries the rest, which goes first next time`() {
        val carry = PcmCarry(8)
        val sink = Sink(limit = 2)
        assertEquals(2, carry.write(samples(1, 2, 3, 4), 4, sink::write))
        assertEquals(2, carry.pending)
        sink.limit = Int.MAX_VALUE
        assertEquals(4, carry.write(samples(5, 6), 2, sink::write))
        assertEquals(listOf<Short>(1, 2, 3, 4, 5, 6), sink.got)
        assertEquals(0, carry.pending)
    }

    @Test fun `while the carry can't drain, new samples queue behind it`() {
        val carry = PcmCarry(8)
        val sink = Sink(limit = 0)
        carry.write(samples(1, 2), 2, sink::write)
        carry.write(samples(3, 4), 2, sink::write)
        assertEquals(4, carry.pending)
        sink.limit = Int.MAX_VALUE
        carry.write(samples(5, 6), 2, sink::write)
        assertEquals(listOf<Short>(1, 2, 3, 4, 5, 6), sink.got)
    }

    @Test fun `when full the oldest samples are dropped`() {
        val carry = PcmCarry(4)
        val sink = Sink(limit = 0)
        carry.write(samples(1, 2, 3, 4), 4, sink::write)
        carry.write(samples(5, 6), 2, sink::write)
        assertEquals(4, carry.pending)
        sink.limit = Int.MAX_VALUE
        carry.write(ShortArray(0), 0, sink::write)
        assertEquals(listOf<Short>(3, 4, 5, 6), sink.got)
    }

    @Test fun `more than the capacity keeps the newest`() {
        val carry = PcmCarry(4)
        val sink = Sink(limit = 0)
        carry.write(samples(1, 2, 3, 4, 5, 6), 6, sink::write)
        sink.limit = Int.MAX_VALUE
        carry.write(ShortArray(0), 0, sink::write)
        assertEquals(listOf<Short>(3, 4, 5, 6), sink.got)
    }

    @Test fun `errors are passed through`() {
        val carry = PcmCarry(8)
        assertEquals(-6, carry.write(samples(1, 2), 2, Sink(error = -6)::write))
    }

    @Test fun `clear forgets carried samples`() {
        val carry = PcmCarry(8)
        carry.write(samples(1, 2), 2, Sink(limit = 0)::write)
        carry.clear()
        assertEquals(0, carry.pending)
    }

    @Test fun `samples are kept when the sink fails, and drained carry samples still count`() {
        val carry = PcmCarry(8)
        val sink = Sink(limit = 0)
        carry.write(samples(1, 2), 2, sink::write)
        sink.limit = Int.MAX_VALUE
        var calls = 0
        val failSecond: (ShortArray, Int, Int) -> Int = { data, offset, length ->
            if (calls++ == 0) sink.write(data, offset, length) else -6
        }
        assertEquals(2, carry.write(samples(3, 4), 2, failSecond))
        assertEquals(2, carry.pending)
        assertEquals(-6, carry.write(samples(5, 6), 2, Sink(error = -6)::write))
        assertEquals(4, carry.pending)
        carry.write(ShortArray(0), 0, sink::write)
        assertEquals(listOf<Short>(1, 2, 3, 4, 5, 6), sink.got)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an odd capacity is rejected`() {
        PcmCarry(7)
    }
}
