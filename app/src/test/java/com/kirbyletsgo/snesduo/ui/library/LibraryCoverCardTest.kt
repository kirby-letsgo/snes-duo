package com.kirbyletsgo.snesduo.ui.library

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import com.kirbyletsgo.snesduo.library.artwork.CoverImages
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.RomFolderEntity
import com.kirbyletsgo.snesduo.testing.Screenshots
import com.kirbyletsgo.snesduo.testing.renderToBitmap
import com.kirbyletsgo.snesduo.ui.cover.CoverBitmaps
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDisplayManager

/** The library on the RP Duo's top screen (about 832×468 dp), one card with a cover and the rest with text labels. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w832dp-h468dp-mdpi")
class LibraryCoverCardTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val tmp = TemporaryFolder()

    /** A synthetic landscape "box": two flat colours and a band, no text (fonts would make the reference flaky). */
    private fun coverFile(): File {
        val bitmap = Bitmap.createBitmap(560, 400, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(20, 40, 120))
            drawRect(0f, 150f, 560f, 250f, Paint().apply { color = Color.rgb(230, 200, 40) })
        }
        val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return File(tmp.root, "00000001-1.webp").apply { writeBytes(CoverImages.encode(png)!!) }
    }

    private fun game(crc: Long, title: String, cover: String? = null) = GameEntity(
        crc32 = crc, title = title, headerTitle = title.uppercase(), country = "USA", video = "NTSC",
        mapMode = "LOROM", chip = null, sramBytes = 0, battery = false, fileUri = "f/$title.sfc",
        fileName = "$title.sfc", folderUri = "f", sizeBytes = 0x80000, lastModified = 1L, coverPath = cover,
        coverState = if (cover != null) 1 else 0
    )

    @Test fun `with one screen there's no companion pack hint`() {
        val state = LibraryUiState(
            items = listOf(LibraryItem.Game(game(2, "F-Zero (USA)"))),
            folders = listOf(RomFolderEntity("f", "ROMs", 1L)),
            loaded = true
        )
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                LibraryApp(state, emptyFlow(), busy = false, actions = LibraryActions({}, {}, {}, {}, {}, {}, {}))
            }
        }
        compose.onNode(hasText("Play")).assertExists()
        compose.onNode(hasText("Companion pack")).assertDoesNotExist()
    }

    @Test fun `a card with a cover shows the art and keeps its menu`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp") // the RP Duo's bottom screen: the X hint shows
        val path = coverFile().path
        CoverBitmaps.load(path, 220) // CardCoverSize (220 dp) at mdpi: drawn on the first frame
        val state = LibraryUiState(
            items = listOf(
                LibraryItem.Game(game(1, "Axelay (USA)", cover = path)),
                LibraryItem.Game(game(2, "F-Zero (USA)")),
                LibraryItem.Game(game(3, "Super Metroid (Japan, USA)"))
            ),
            folders = listOf(RomFolderEntity("f", "ROMs", 1L)),
            loaded = true
        )
        val bitmap = compose.renderToBitmap {
            MaterialTheme(colorScheme = darkColorScheme()) {
                LibraryApp(state, emptyFlow(), busy = false, actions = LibraryActions({}, {}, {}, {}, {}, {}, {}))
            }
        }
        Screenshots().verify("library-covers-832x468", bitmap)
        compose.onNodeWithContentDescription("Axelay (USA)").assertExists()
        val titles = compose.onAllNodesWithTag(CartridgeTags.TITLE, useUnmergedTree = true)
        assertEquals(2, titles.fetchSemanticsNodes().size) // the covered card shows no text label
        compose.onNode(hasTestTag(CartridgeTags.TITLE) and hasText("Axelay (USA)"), useUnmergedTree = true)
            .assertDoesNotExist()
        val menus = compose.onAllNodesWithTag(CartridgeTags.MENU, useUnmergedTree = true)
        assertEquals(3, menus.fetchSemanticsNodes().size)
    }
}
