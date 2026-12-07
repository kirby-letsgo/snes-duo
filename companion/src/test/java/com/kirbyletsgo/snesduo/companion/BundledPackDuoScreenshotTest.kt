package com.kirbyletsgo.snesduo.companion

import androidx.compose.ui.test.junit4.createComposeRule
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * First pages on the Retroid Pocket Duo's second screen (640x480 dp, measured: 1280x960 px at density 320):
 * `packs/<pack>-<page>-duo.png`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w640dp-h480dp-mdpi")
class BundledPackDuoScreenshotTest(private val pack: String, private val page: String) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun firstPage() {
        val shots = PackScreenshots(compose, File("src/test/screenshots/packs"))
        shots.verify("$pack-$page-duo", shots.renderPage(pack, page))
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun cases(): List<Array<Any>> = BundledPackCases.FIRST_PAGES.map { arrayOf(it.first, it.second) }
    }
}
