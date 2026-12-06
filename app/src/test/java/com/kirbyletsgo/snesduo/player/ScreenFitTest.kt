package com.kirbyletsgo.snesduo.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenFitTest {
    @Test fun `four three fills height`() {
        val v = ScreenFit.viewport(1920, 1080, 256, 224, AspectMode.FOUR_THREE, false)
        assertEquals(Viewport(240, 0, 1440, 1080), v)
    }

    @Test fun `pixel perfect integer scale`() {
        val v = ScreenFit.viewport(1920, 1080, 256, 224, AspectMode.PIXEL_PERFECT, true)
        assertEquals(Viewport(448, 92, 1024, 896), v)
    }

    @Test fun `hi-res frames fit like their base resolution`() {
        assertEquals(
            ScreenFit.viewport(1920, 1080, 256, 224, AspectMode.PIXEL_PERFECT, true),
            ScreenFit.viewport(1920, 1080, 512, 448, AspectMode.PIXEL_PERFECT, true)
        )
    }

    @Test fun `four three integer scales vertically`() {
        val v = ScreenFit.viewport(1920, 1080, 256, 224, AspectMode.FOUR_THREE, true)
        assertEquals(Viewport(362, 92, 1195, 896), v)
    }

    @Test fun `stretch fills the surface`() {
        val v = ScreenFit.viewport(1920, 1080, 256, 224, AspectMode.STRETCH, true)
        assertEquals(Viewport(0, 0, 1920, 1080), v)
    }

    @Test fun `integer scale never drops below one`() {
        assertEquals(256, ScreenFit.viewport(200, 150, 256, 224, AspectMode.PIXEL_PERFECT, true).width)
    }

    @Test fun `base size halves hi-res and interlaced`() {
        assertEquals(256 to 239, ScreenFit.baseSize(512, 478))
        assertEquals(256 to 224, ScreenFit.baseSize(256, 224))
    }

    @Test fun `empty video size returns the full surface without throwing`() {
        assertEquals(Viewport(0, 0, 1920, 1080), ScreenFit.viewport(1920, 1080, 0, 0, AspectMode.PIXEL_PERFECT, true))
    }

    @Test fun `negative surface gives a non negative viewport`() {
        assertEquals(Viewport(0, 0, 0, 0), ScreenFit.viewport(-5, -5, 256, 224, AspectMode.STRETCH, false))
    }
}
