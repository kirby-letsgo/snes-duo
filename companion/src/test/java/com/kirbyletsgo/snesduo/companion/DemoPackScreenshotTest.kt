package com.kirbyletsgo.snesduo.companion

import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The demo pack with its sample snapshot against `src/test/screenshots` (see [PackScreenshots]). Re-record with
 *   ./gradlew :companion:testDebugUnitTest --tests '*DemoPackScreenshotTest' -PrecordScreenshots
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Rendered at the 538x468 design size (PackScreen.DEFAULT); mdpi keeps the references small.
@Config(sdk = [34], qualifiers = "w538dp-h468dp-mdpi")
class DemoPackScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val packDir = File("src/test/fixtures/demo-pack")
    private val shots by lazy { PackScreenshots(compose, File("src/test/screenshots")) }
    private val sample by lazy { JsonTree.parseObject(File(packDir, "sample-snapshot.json").readText()) }

    @Test
    fun statusTab() = shots.verify("demo-status", shots.render(packDir, sample))

    @Test
    fun itemsTab() = shots.verify(
        "demo-items",
        // .screen > [title, tabs] > tabs > [tab-bar, tab-content] > tab-bar > [Status, Items]
        shots.render(packDir, sample) { c -> c.tree!!.tap(c.tree!!.root.children[1].children[0].children[1]) }
    )

    @Test
    fun scriptFailureCard() = shots.verify(
        "demo-failure",
        shots.render(packDir, sample) { c ->
            c.showScriptFailure(ScriptFailure("main.lua:9: attempt to index a nil value", paused = true))
        }
    )
}
