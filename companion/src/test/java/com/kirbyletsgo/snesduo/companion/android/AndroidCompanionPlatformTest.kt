package com.kirbyletsgo.snesduo.companion.android

import androidx.compose.ui.graphics.asAndroidBitmap
import com.kirbyletsgo.snesduo.companion.PixelAtlas
import com.kirbyletsgo.snesduo.companion.PixelImage
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidCompanionPlatformTest {
    private val atlas =
        PixelAtlas.parse("""{"palette":{".":"transparent","r":"#ff0000"},"sprites":{"dot":["r.","rr"]}}""")
    private val platform =
        AndroidCompanionPlatform(Files.createTempDirectory("p").toFile(), emptyList(), mapOf("icons" to atlas))

    @Test
    fun atlasSpritesBecomeCachedBitmaps() {
        val image = platform.loadImage("atlas:icons#dot")!!
        val bitmap = image.asAndroidBitmap()
        assertEquals(2, bitmap.width)
        assertEquals(2, bitmap.height)
        assertEquals(0xFFFF0000.toInt(), bitmap.getPixel(0, 0))
        assertEquals(0, bitmap.getPixel(1, 0))
        assertSame(image, platform.loadImage("atlas:icons#dot"))
    }

    @Test
    fun unknownOrMalformedSpritesAreNull() {
        assertNull(platform.loadImage("atlas:icons#nope"))
        assertNull(platform.loadImage("atlas:other#dot"))
        assertNull(platform.loadImage("atlas:bad"))
    }

    @Test
    fun onlyExistingSpritesAreCached() {
        // A script can bind any string as an image source: misses must not grow the cache.
        repeat(1000) { assertNull(platform.loadImage("atlas:icons#miss-$it")) }
        assertEquals(0, platform.cachedSprites)
        platform.loadImage("atlas:icons#dot")
        platform.loadImage("atlas:icons#dot")
        assertEquals(1, platform.cachedSprites)
    }

    @Test
    fun rasterizesPixelImages() {
        val bitmap = platform.rasterize(PixelImage(3, 1, intArrayOf(0xFF00FF00.toInt(), 0, 0))).asAndroidBitmap()
        assertEquals(3, bitmap.width)
        assertEquals(0xFF00FF00.toInt(), bitmap.getPixel(0, 0))
    }
}
