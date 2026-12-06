package com.kirbyletsgo.snesduo.companion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the demo pack with its sample snapshot through the real companion UI and compares it with the reference
 * images in `src/test/screenshots` (gba-duo's PackScreenshotTest approach). After an intended visual change:
 *   ./gradlew :companion:testDebugUnitTest --tests '*DemoPackScreenshotTest' -PrecordScreenshots
 * On a mismatch the actual image and a diff (changed pixels red) go to `build/screenshots/`.
 *
 * The Compose view is drawn into a software canvas rather than with `captureToImage()`: that waits for a
 * frame-commit callback Robolectric 4.14 never delivers here (it times out after 2 s).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// The Thor's bottom screen is 1240x1080 px, about 538x468 dp; mdpi keeps the references small.
@Config(sdk = [34], qualifiers = "w538dp-h468dp-mdpi")
class DemoPackScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val packDir = File("src/test/fixtures/demo-pack")
    private val references = File("src/test/screenshots")
    private val output = File("build/screenshots")
    private val record = System.getProperty("snesduo.recordScreenshots", "false") != "false"

    private fun render(after: (CompanionController) -> Unit = {}): Bitmap {
        val builtIn = PackStyles.builtInFrom(File("src/main/assets/${PackStyles.BUILT_IN_ASSET}").readText())
        val pack = (PackLoader.load(packDir) as PackLoader.Result.Ok).pack
        assertTrue("demo pack warnings: ${pack.warnings}", pack.warnings.isEmpty())
        val controller = CompanionController(builtIn)
        controller.showPack(pack)
        controller.update(JsonTree.parseObject(File(packDir, "sample-snapshot.json").readText()))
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

    @Test
    fun statusTab() = verify("demo-status", render())

    @Test
    fun itemsTab() = verify(
        "demo-items",
        // .screen > [title, tabs] > tabs > [tab-bar, tab-content] > tab-bar > [Status, Items]
        render { c -> c.tree!!.tap(c.tree!!.root.children[1].children[0].children[1]) }
    )

    @Test
    fun scriptFailureCard() = verify(
        "demo-failure",
        render { c -> c.showScriptFailure(ScriptFailure("main.lua:9: attempt to index a nil value", paused = true)) }
    )

    private fun verify(name: String, actual: Bitmap) {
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

    /** Some ARGB channel of [a] and [e] differs by more than [CHANNEL_TOLERANCE]. */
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
