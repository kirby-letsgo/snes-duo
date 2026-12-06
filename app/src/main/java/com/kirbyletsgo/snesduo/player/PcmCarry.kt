package com.kirbyletsgo.snesduo.player

/**
 * Samples a non-blocking audio write didn't accept, written first next time so nothing is silently skipped.
 * Bounded: when full, the oldest samples go (the speaker is far behind anyway, and rate control catches up).
 * [capacity] counts int16 samples (2 per stereo frame), so it must be even and positive.
 */
class PcmCarry(private val capacity: Int) {
    init {
        require(capacity > 0 && capacity % 2 == 0) { "Capacity must be a positive even sample count, was $capacity" }
    }

    private val buf = ShortArray(capacity)
    private var size = 0

    /** Samples waiting to be written. */
    val pending: Int get() = size

    fun clear() {
        size = 0
    }

    /**
     * Writes carried samples, then the first [count] of [data], through [sink] (which returns samples accepted, or a
     * negative error code). Keeps whatever isn't accepted, also when the sink fails. Returns samples accepted this
     * call, or the sink's error code if it failed before accepting anything. A partial drain followed by an error
     * returns the drained count (those samples did reach the sink); the error shows up again on the next call.
     */
    fun write(data: ShortArray, count: Int, sink: (ShortArray, Int, Int) -> Int): Int {
        val drained = if (size > 0) drain(sink) else 0
        if (drained < 0 || size > 0) {
            // The sink failed, or is still busy with older samples: these wait their turn.
            keep(data, 0, count)
            return drained
        }
        val n = if (count > 0) sink(data, 0, count) else 0
        if (n < 0) {
            keep(data, 0, count)
            return if (drained > 0) drained else n
        }
        keep(data, n, count - n)
        return drained + n
    }

    private fun drain(sink: (ShortArray, Int, Int) -> Int): Int {
        val n = sink(buf, 0, size)
        if (n >= 0) dropOldest(n)
        return n
    }

    private fun dropOldest(n: Int) {
        System.arraycopy(buf, n, buf, 0, size - n)
        size -= n
    }

    private fun keep(data: ShortArray, from: Int, count: Int) {
        if (count <= 0) return
        if (count >= capacity) {
            System.arraycopy(data, from + count - capacity, buf, 0, capacity)
            size = capacity
            return
        }
        val overflow = size + count - capacity
        if (overflow > 0) dropOldest(overflow)
        System.arraycopy(data, from, buf, size, count)
        size += count
    }
}
