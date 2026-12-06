package com.kirbyletsgo.snesduo.player

import org.junit.Assert.assertEquals
import org.junit.Test

class RateControlTest {
    private val control = RateControl(nominal = 48000.0, targetFrames = 1000)

    @Test fun `on target plays at nominal rate`() = assertEquals(48000.0, control.next(1000), 1e-6)

    @Test fun `empty queue speeds up by max drift`() = assertEquals(48240.0, control.next(0), 1e-6)

    @Test fun `double queue slows down by max drift`() = assertEquals(47760.0, control.next(2000), 1e-6)

    @Test fun `far over target is clamped`() = assertEquals(47760.0, control.next(100_000), 1e-6)

    @Test fun `halfway is proportional`() = assertEquals(48120.0, control.next(500), 1e-6)
}
