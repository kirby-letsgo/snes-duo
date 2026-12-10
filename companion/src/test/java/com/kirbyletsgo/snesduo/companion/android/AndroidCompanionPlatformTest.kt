package com.kirbyletsgo.snesduo.companion.android

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.text.font.FontFamily
import com.kirbyletsgo.snesduo.companion.PixelAtlas
import com.kirbyletsgo.snesduo.companion.PixelImage
import com.kirbyletsgo.snesduo.companion.style.FontFace
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    private val packDir = Files.createTempDirectory("p").toFile()
    private val platform = AndroidCompanionPlatform(packDir, emptyList(), mapOf("icons" to atlas))

    private fun png(name: String, width: Int, height: Int) {
        val file = File(packDir, "assets/$name").apply { parentFile!!.mkdirs() }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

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

    @Test
    fun sampleSizeIsTheSmallestPowerOfTwoWithinTheBudget() {
        assertEquals(1, AndroidCompanionPlatform.sampleSize(2048, 2048))
        assertEquals(2, AndroidCompanionPlatform.sampleSize(2049, 2048))
        assertEquals(8, AndroidCompanionPlatform.sampleSize(16000, 16000))
        assertEquals(4, AndroidCompanionPlatform.sampleSize(10, 10, maxPixels = 9))
    }

    @Test
    fun smallImagesLoadAtFullSizeAndAreCached() {
        png("bg.png", 40, 20)
        val image = platform.loadImage("asset:bg.png")!!
        assertEquals(40, image.width)
        assertSame(image, platform.loadImage("asset:bg.png"))
    }

    @Test
    fun imagesOverThePixelBudgetAreDownsampled() {
        png("huge.png", 4096, 2048)
        val image = platform.loadImage("asset:huge.png")!!
        assertEquals(2048, image.width)
        assertTrue(image.width * image.height <= AndroidCompanionPlatform.MAX_IMAGE_PIXELS)
    }

    @Test
    fun brokenOrOversizedImageFilesAreNull() {
        File(packDir, "assets").mkdirs()
        File(packDir, "assets/bad.png").writeText("not a png")
        File(packDir, "assets/big.png").writeBytes(ByteArray(AndroidCompanionPlatform.MAX_IMAGE_BYTES + 1))
        assertNull(platform.loadImage("asset:bad.png"))
        assertNull(platform.loadImage("asset:big.png"))
    }

    @Test
    fun unreadableFontsFallBackToTheDefault() {
        val font = File(packDir, "assets/broken.ttf").apply {
            parentFile!!.mkdirs()
            writeText("not a font")
        }
        val withFace = AndroidCompanionPlatform(packDir, listOf(FontFace("Pack", font, 400, false)))
        assertEquals(FontFamily.Default, withFace.fontFamily(listOf("Pack")))
        assertEquals(FontFamily.Monospace, withFace.fontFamily(listOf("Pack", "monospace")))
        assertEquals(FontFamily.Default, withFace.fontFamily(listOf("asset-font:broken.ttf")))
    }
}
