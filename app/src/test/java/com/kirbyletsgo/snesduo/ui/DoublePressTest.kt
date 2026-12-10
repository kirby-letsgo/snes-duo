package com.kirbyletsgo.snesduo.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoublePressTest {
    private var now = 10_000L
    private val press = DoublePress(windowMs = 2_000L) { now }

    @Test fun `a second press within the window counts, a late one starts over`() {
        assertFalse(press.press())
        now += 1_500L
        assertTrue(press.press())
        now += 100L
        assertFalse(press.press()) // the pair was used up
        now += 2_500L
        assertFalse(press.press()) // too late: this is a new first press
        now += 2_000L
        assertTrue(press.press())
    }
}
