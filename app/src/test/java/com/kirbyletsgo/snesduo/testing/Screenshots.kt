package com.kirbyletsgo.snesduo.testing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import java.io.File
import kotlin.math.abs
import org.junit.Assert.fail

/**
 * Compares rendered bitmaps with reference PNGs in [references], as the companion module's DemoPackScreenshotTest
 * does. After an intended visual change, re-record with
 *   ./gradlew :app:testDebugUnitTest --tests '<test>' -PrecordScreenshots
 * and look at the new PNGs before committing them. On a mismatch the actual image and a diff (changed pixels red)
 * go to [output].
 */
class Screenshots(
    private val references: File = File("src/test/screenshots"),
    private val output: File = File("build/screenshots")
) {
    private val record = System.getProperty("snesduo.recordScreenshots", "false") != "false"

    fun verify(name: String, actual: Bitmap) {
        val reference = File(references, "$name.png")
        if (record) {
            reference.parentFile?.mkdirs()
            reference.outputStream().use { actual.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return
        }
        if (!reference.isFile) fail("No reference image for '$name'; record one with -PrecordScreenshots")
        val expected = BitmapFactory.decodeFile(reference.path)
        if (expected.width != actual.width || expected.height != actual.height) {
            save(name, actual, null)
            fail("'$name' is ${actual.width}x${actual.height}, reference is ${expected.width}x${expected.height}")
        }
        val diff = Bitmap.createBitmap(actual.width, actual.height, Bitmap.Config.ARGB_8888)
        var changed = 0
        for (y in 0 until actual.height) {
            for (x in 0 until actual.width) {
                val e = expected.getPixel(x, y)
                val differs = differs(actual.getPixel(x, y), e)
                if (differs) changed++
                diff.setPixel(x, y, if (differs) Color.RED else (e and 0x00FFFFFF) or 0x40000000)
            }
        }
        val allowed = actual.width * actual.height * PIXEL_TOLERANCE
        if (changed > allowed) {
            save(name, actual, diff)
            fail("'$name' differs in $changed pixels (allowed ${allowed.toInt()}); see ${output.absolutePath}")
        }
    }

    private fun differs(a: Int, e: Int): Boolean =
        listOf(24, 16, 8, 0).any { s -> abs((a ushr s and 0xFF) - (e ushr s and 0xFF)) > CHANNEL_TOLERANCE }

    private fun save(name: String, actual: Bitmap, diff: Bitmap?) {
        output.mkdirs()
        File(output, "$name-actual.png").outputStream().use { actual.compress(Bitmap.CompressFormat.PNG, 100, it) }
        diff?.let { d ->
            File(output, "$name-diff.png").outputStream().use { d.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private companion object {
        const val CHANNEL_TOLERANCE = 40
        const val PIXEL_TOLERANCE = 0.002f
    }
}

/**
 * Sets [content] and draws the compose root into a software canvas. Not captureToImage(): that waits for a
 * frame-commit callback Robolectric 4.14 never delivers.
 */
fun ComposeContentTestRule.renderToBitmap(content: @Composable () -> Unit): Bitmap {
    var view: View? = null
    setContent {
        view = LocalView.current
        content()
    }
    waitForIdle()
    val host = view!!
    val bitmap = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
    runOnUiThread { host.draw(Canvas(bitmap)) }
    return bitmap
}
