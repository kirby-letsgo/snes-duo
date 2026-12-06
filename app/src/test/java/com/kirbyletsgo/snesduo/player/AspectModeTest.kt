package com.kirbyletsgo.snesduo.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AspectModeTest {
    @Test fun `next cycles through all modes`() {
        assertEquals(AspectMode.PIXEL_PERFECT, AspectMode.FOUR_THREE.next())
        assertEquals(AspectMode.STRETCH, AspectMode.PIXEL_PERFECT.next())
        assertEquals(AspectMode.FOUR_THREE, AspectMode.STRETCH.next())
    }

    @Test fun `fromName tolerates junk`() {
        assertEquals(AspectMode.STRETCH, AspectMode.fromName("STRETCH"))
        assertNull(AspectMode.fromName("WIDE"))
        assertNull(AspectMode.fromName(null))
    }

    @Test fun `labels`() {
        assertEquals("4:3", AspectMode.FOUR_THREE.label)
        assertEquals("8:7 (pixel-perfect)", AspectMode.PIXEL_PERFECT.label)
    }
}
