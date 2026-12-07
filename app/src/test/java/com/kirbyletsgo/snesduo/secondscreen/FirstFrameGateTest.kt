package com.kirbyletsgo.snesduo.secondscreen

import org.junit.Assert.assertEquals
import org.junit.Test

class FirstFrameGateTest {
    private val posted = mutableListOf<Runnable>()
    private val delayed = mutableListOf<Pair<Runnable, Long>>()
    private var runs = 0
    private val gate = FirstFrameGate(post = { posted += it }, postDelayed = { r, ms -> delayed += r to ms }) { runs++ }

    @Test fun `a frame commit first runs the action once, and the timeout later does nothing`() {
        gate.arm(1500)
        assertEquals(1500L, delayed.single().second)
        gate.onFrameCommitted()
        assertEquals(0, runs) // hops to the main thread first
        posted.single().run()
        assertEquals(1, runs)
        delayed.single().first.run()
        assertEquals(1, runs)
    }

    @Test fun `the timeout first runs the action once, and a late frame commit does nothing`() {
        gate.arm(1500)
        delayed.single().first.run()
        assertEquals(1, runs)
        gate.onFrameCommitted()
        posted.single().run()
        assertEquals(1, runs)
    }
}
