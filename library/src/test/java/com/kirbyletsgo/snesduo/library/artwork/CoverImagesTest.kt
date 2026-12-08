package com.kirbyletsgo.snesduo.library.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverImagesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun encoded(w: Int, h: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG): ByteArray {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(200, 40, 40)) }
        return ByteArrayOutputStream().also { bitmap.compress(format, 90, it) }.toByteArray()
    }

    private fun size(bytes: ByteArray): Pair<Int, Int> {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        return bitmap.width to bitmap.height
    }

    @Test fun `a large png becomes a webp no longer than 480 px`() {
        val webp = CoverImages.encode(encoded(1400, 1000))!!
        assertArrayEquals("RIFF".toByteArray(), webp.copyOfRange(0, 4))
        assertArrayEquals("WEBP".toByteArray(), webp.copyOfRange(8, 12))
        val (w, h) = size(webp)
        assertEquals(480, w)
        assertTrue(h in 340..344)
    }

    @Test fun `a jpeg is accepted and a small image keeps its size`() {
        assertEquals(300 to 200, size(CoverImages.encode(encoded(300, 200, Bitmap.CompressFormat.JPEG))!!))
    }

    @Test fun `anything that isn't a png, jpeg or webp is refused`() {
        assertNull(CoverImages.encode("<html>Not found</html>".toByteArray()))
        assertNull(CoverImages.encode("GIF89a".toByteArray() + ByteArray(64)))
        assertNull(CoverImages.encode(ByteArray(0)))
    }

    @Test fun `too small, too large or corrupt images are refused`() {
        assertNull(CoverImages.encode(encoded(20, 20)))
        assertNull(CoverImages.encode(encoded(64, 64).copyOf(40)))
        val huge = encoded(64, 64).copyOf(CoverImages.MAX_INPUT_BYTES + 1)
        assertNull(CoverImages.encode(huge))
        assertFalse(CoverImages.acceptsSize(20_000, 6_000)) // over 12 000 px
        assertFalse(CoverImages.acceptsSize(300, 31)) // a sliver
        assertFalse(CoverImages.acceptsSize(1_000, 200)) // 5:1
        assertTrue(CoverImages.acceptsSize(800, 200)) // 4:1
        assertTrue(CoverImages.acceptsSize(3_000, 12_000))
    }

    @Test fun `reading stops past the cap`() {
        assertNotNull(CoverImages.readBounded(ByteArrayInputStream(ByteArray(1000))))
        assertNull(CoverImages.readBounded(ByteArrayInputStream(ByteArray(CoverImages.MAX_INPUT_BYTES + 1))))
    }

    @Test fun `a cached cover decodes subsampled for its view`() {
        val file = File(tmp.root, "c.webp").apply { writeBytes(CoverImages.encode(encoded(960, 640))!!) }
        val bitmap = CoverImages.decode(file, 100, 100)!!
        assertTrue(bitmap.width in 100..240)
        assertTrue(bitmap.height >= 80)
        assertNull(CoverImages.decode(File(tmp.root, "missing.webp"), 100, 100))
    }
}
