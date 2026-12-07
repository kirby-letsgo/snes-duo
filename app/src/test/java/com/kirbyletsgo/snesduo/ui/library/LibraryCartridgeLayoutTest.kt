package com.kirbyletsgo.snesduo.ui.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.RomFolderEntity
import com.kirbyletsgo.snesduo.library.db.ScanErrorEntity
import java.io.File
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Lays out the library grid on the Retroid Pocket Duo's top screen (1920x1080 px at 369 dpi, about 832x468 dp) with
 * titles long enough to wrap to three lines, and checks that no title runs under a card's ⋮ menu, that long and short
 * titles start at the same height, and that the region line stays clear of both. A rendering of the grid goes to
 * `build/screenshots/library-long-titles.png` for a look by eye.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w832dp-h468dp-mdpi")
class LibraryCartridgeLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private val firstRow = listOf(
        "Legend of Zelda, The - A Link to the Past (USA)",
        "Axelay (USA)",
        "Super Mario World 2 - Yoshi's Island (USA) (Rev 1)",
        "F-Zero (USA)"
    )
    private val secondRow = listOf("Super Mario RPG - Legend of the Seven Stars (USA)", "Super Metroid (Japan, USA)")

    private fun game(crc: Long, title: String, chip: String? = null) = GameEntity(
        crc32 = crc, title = title, headerTitle = title.uppercase(), country = "USA", video = "NTSC",
        mapMode = "LOROM", chip = chip, sramBytes = 8192, battery = true, fileUri = "f/$title.sfc",
        fileName = "$title.sfc", folderUri = "f", sizeBytes = 0x80000, lastModified = 1L
    )

    /** Renders the library; [controller] puts the UI in key input mode, as a D-pad press on the device does. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun render(controller: Boolean = false) {
        val games = (firstRow + secondRow).mapIndexed { i, title ->
            LibraryItem.Game(game(i.toLong(), title, chip = if (title.contains("Yoshi")) "Super FX" else null))
        }
        val broken = LibraryItem.Unreadable(
            ScanErrorEntity(
                "f/Teenage Mutant Ninja Turtles IV - Turtles in Time (USA).sfc",
                "Teenage Mutant Ninja Turtles IV - Turtles in Time (USA).sfc",
                "f",
                "bad header",
                1,
                1
            )
        )
        val state = LibraryUiState(
            items = games + broken,
            folders = listOf(RomFolderEntity("f", "ROMs", 1L)),
            loaded = true
        )
        val actions = LibraryActions({}, {}, {}, {}, {}, {}, {})
        var view: View? = null
        compose.setContent {
            view = LocalView.current
            val inputMode = LocalInputModeManager.current
            SideEffect { if (controller) inputMode.requestInputMode(InputMode.Keyboard) }
            MaterialTheme(colorScheme = darkColorScheme()) {
                LibraryApp(state, emptyFlow(), busy = false, actions = actions)
            }
        }
        compose.waitForIdle()
        saveScreenshot(view!!)
    }

    private fun saveScreenshot(host: View) {
        val bitmap = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { host.draw(Canvas(bitmap)) }
        val output = File("build/screenshots").apply { mkdirs() }
        File(output, "library-long-titles.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun boundsOf(tag: String): List<DpRect> {
        val nodes = compose.onAllNodesWithTag(tag, useUnmergedTree = true)
        return nodes.fetchSemanticsNodes().indices.map { nodes[it].getUnclippedBoundsInRoot() }
    }

    private fun title(text: String): SemanticsNodeInteraction =
        compose.onNode(hasTestTag(CartridgeTags.TITLE) and hasText(text), useUnmergedTree = true)

    private fun subtitle(text: String): SemanticsNodeInteraction =
        compose.onAllNodesWithTag(CartridgeTags.SUBTITLE, useUnmergedTree = true).filterToOne(hasText(text))

    private fun DpRect.intersects(other: DpRect): Boolean =
        left < other.right && other.left < right && top < other.bottom && other.top < bottom

    @Test
    fun longTitlesWrapClearOfTheMenu() {
        render()
        val titles = boundsOf(CartridgeTags.TITLE)
        val menus = boundsOf(CartridgeTags.MENU)
        // Six games and one unreadable file, in two rows of four on this screen; the unreadable one has no menu.
        assertEquals(firstRow.size + secondRow.size + 1, titles.size)
        assertEquals(firstRow.size + secondRow.size, menus.size)
        for (t in titles) {
            for (m in menus) assertFalse("title $t runs under menu $m", t.intersects(m))
        }
        // The long titles really do wrap to several lines, at the 16sp titleMedium line height.
        val zelda = title(firstRow[0]).getUnclippedBoundsInRoot()
        assertTrue("Zelda title is only ${zelda.height} tall", zelda.height >= MULTI_LINE)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun dpadFocusStartsOnTheFirstCartridgeAndSkipsTheMenu() {
        render(controller = true)
        compose.onNode(isFocused()).assert(hasText(firstRow[0]))
        // Right goes to the next cartridge, past the touch-only ⋮ menu beside the title.
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNode(isFocused()).assert(hasText(firstRow[1]))
    }

    @Test
    fun titlesStartAtTheSameHeightWhateverTheirLength() {
        render()
        val tops = firstRow.map { title(it).getUnclippedBoundsInRoot().top }
        assertEquals("title tops $tops", 1, tops.distinct().size)
        // The region lines sit along the bottom of each card, also level across the row.
        val regionTops = boundsOf(CartridgeTags.SUBTITLE).map { it.top }.filter { it < tops[0] + ROW_HEIGHT }
        assertEquals("region tops $regionTops", 1, regionTops.distinct().size)
    }

    @Test
    fun regionLineStaysClearOfTitleAndMenu() {
        render()
        val titles = boundsOf(CartridgeTags.TITLE)
        val menus = boundsOf(CartridgeTags.MENU)
        val regions = boundsOf(CartridgeTags.SUBTITLE)
        for (r in regions) {
            assertTrue("region line $r is squashed", r.height >= ONE_LINE)
            for (t in titles) assertFalse("region $r overlaps title $t", r.intersects(t))
            for (m in menus) assertFalse("region $r overlaps menu $m", r.intersects(m))
        }
        // A region line with a chip, under a three-line title, is still on screen below it.
        val yoshi = subtitle("USA · Super FX").getUnclippedBoundsInRoot()
        val yoshiTitle = title(firstRow[2]).getUnclippedBoundsInRoot()
        assertTrue("region line $yoshi not below title $yoshiTitle", yoshi.top >= yoshiTitle.bottom)
    }

    private companion object {
        val MULTI_LINE: Dp = 48.dp
        val ONE_LINE: Dp = 18.dp
        val ROW_HEIGHT: Dp = 120.dp
    }
}
