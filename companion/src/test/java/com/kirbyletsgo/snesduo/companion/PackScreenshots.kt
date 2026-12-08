package com.kirbyletsgo.snesduo.companion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Assert.fail

/**
 * Renders a pack folder with a snapshot through the real companion UI and compares the picture with a reference PNG
 * in [references] (gba-duo's PackScreenshotTest approach). Re-record after an intended change with
 * `-PrecordScreenshots`; on a mismatch the actual image and a diff go to `build/screenshots/`. The Compose view is
 * drawn into a software canvas: `captureToImage()` waits for a frame callback Robolectric 4.14 never delivers.
 * The pack and its styles must load without warnings.
 */
class PackScreenshots(private val compose: ComposeContentTestRule, private val references: File) {
    private val output = File("build/screenshots")
    private val record = System.getProperty("snesduo.recordScreenshots", "false") != "false"

    fun render(packDir: File, values: Map<String, Any?>, after: (CompanionController) -> Unit = {}): Bitmap {
        val builtIn = PackStyles.builtInFrom(File("src/main/assets/${PackStyles.BUILT_IN_ASSET}").readText())
        val result = PackLoader.load(packDir)
        assertTrue("${packDir.name}: $result", result is PackLoader.Result.Ok)
        val pack = (result as PackLoader.Result.Ok).pack
        assertTrue("${packDir.name} warnings: ${pack.warnings}", pack.warnings.isEmpty())
        val controller = CompanionController(builtIn)
        controller.showPack(pack)
        controller.update(values)
        var view: View? = null
        compose.setContent {
            view = LocalView.current
            controller.Content()
        }
        compose.waitForIdle()
        compose.runOnUiThread { after(controller) }
        compose.waitForIdle()
        assertTrue("style warnings: ${controller.tree!!.warnings}", controller.tree!!.warnings.isEmpty())
        val host = view!!
        val bitmap = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { host.draw(Canvas(bitmap)) }
        return bitmap
    }

    /** [pack]'s [page] from `../packs/<pack>/sample-snapshot.json`, with that page's tab lit. */
    fun renderPage(pack: String, page: String): Bitmap {
        val dir = File("../packs/$pack")
        val values = JsonTree.parseObject(File(dir, "sample-snapshot.json").readText()) + ("tab" to mapOf(page to true))
        return render(dir, values) { it.applyScriptResult(mapOf("navigate" to page)) }
    }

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
