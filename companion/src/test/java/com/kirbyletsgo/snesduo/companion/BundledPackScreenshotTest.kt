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
 * Each page of each bundled pack at the 538x468 design size, against `src/test/screenshots/packs/<pack>-<page>.png`.
 * Re-record with ./gradlew :companion:testDebugUnitTest --tests '*BundledPack*ScreenshotTest' -PrecordScreenshots
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w538dp-h468dp-mdpi")
class BundledPackScreenshotTest(private val pack: String, private val page: String) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun page() {
        val shots = PackScreenshots(compose, File("src/test/screenshots/packs"))
        shots.verify("$pack-$page", shots.renderPage(pack, page))
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun cases(): List<Array<Any>> = BundledPackCases.PAGES.map { arrayOf(it.first, it.second) }
    }
}
