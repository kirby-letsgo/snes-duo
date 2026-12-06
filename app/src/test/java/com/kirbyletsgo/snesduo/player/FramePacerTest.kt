package com.kirbyletsgo.snesduo.player

import org.junit.Assert.assertEquals
import org.junit.Test

class FramePacerTest {
    private val ms = 1_000_000L
    private val pacer = FramePacer(fps = 50.0) // 20 ms frames

    @Test fun `first frame waits one frame`() = assertEquals(20 * ms, pacer.delayNanos(0))

    @Test fun `subtracts time already spent`() {
        pacer.delayNanos(0)
        assertEquals(35 * ms, pacer.delayNanos(5 * ms))
    }

    @Test fun `slightly late frame runs immediately and catches up`() {
        pacer.delayNanos(0)
        assertEquals(0L, pacer.delayNanos(45 * ms))
        assertEquals(15 * ms, pacer.delayNanos(45 * ms))
    }

    @Test fun `far behind resyncs instead of racing`() {
        pacer.delayNanos(0)
        assertEquals(0L, pacer.delayNanos(200 * ms))
        assertEquals(20 * ms, pacer.delayNanos(200 * ms))
    }

    @Test fun `reset starts over`() {
        pacer.delayNanos(0)
        pacer.reset()
        assertEquals(20 * ms, pacer.delayNanos(1000 * ms))
    }
}
