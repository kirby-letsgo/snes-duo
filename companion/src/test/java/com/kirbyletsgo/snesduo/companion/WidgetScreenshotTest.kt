package com.kirbyletsgo.snesduo.companion

import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** pips (icons and CSS), cells and a keyed list, rendered from `fixtures/widgets-pack`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w538dp-h468dp-mdpi")
class WidgetScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun widgets() {
        val dir = File("src/test/fixtures/widgets-pack")
        val shots = PackScreenshots(compose, File("src/test/screenshots"))
        shots.verify("widgets", shots.render(dir, JsonTree.parseObject(File(dir, "sample-snapshot.json").readText())))
    }
}
