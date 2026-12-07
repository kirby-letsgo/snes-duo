package com.kirbyletsgo.snesduo.ui.library

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.RomFolderEntity
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The RP Duo's top screen size, so the grid has several columns. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w832dp-h468dp")
class LibrarySelectionTest {
    @get:Rule val compose = createComposeRule()

    private val selected = mutableListOf<LibraryItem?>()
    private val played = mutableListOf<Long>()
    private val packs = mutableListOf<Long>()
    private var foldersOpened = 0
    private var selectedKey by mutableStateOf<String?>(null)
    private val actions = LibraryActions(
        onPlay = { played += it.crc32 },
        onAddFolder = {},
        onRemoveFolder = {},
        onRescan = {},
        onGameSettings = {},
        onCompanionPack = { packs += it.crc32 },
        onSettings = {},
        onSelect = {
            selected += it
            selectedKey = it?.key
        },
        onFolders = { foldersOpened++ }
    )
    private val alpha = game(1, "Alpha")
    private val beta = game(2, "Beta")

    private fun game(crc: Long, title: String) = LibraryItem.Game(
        GameEntity(
            crc32 = crc, title = title, headerTitle = title.uppercase(), country = "USA", video = "NTSC",
            mapMode = "LOROM", chip = null, sramBytes = 0, battery = false, fileUri = "u$crc",
            fileName = "$title.sfc", folderUri = "f", sizeBytes = 1, lastModified = 0
        )
    )

    private fun show(items: List<LibraryItem>, twoScreens: Boolean = false) = compose.setContent {
        MaterialTheme {
            LibraryApp(
                LibraryUiState(items, listOf(RomFolderEntity("content://roms", "ROMs", 0)), loaded = true),
                emptyFlow(),
                busy = false,
                actions = actions,
                tapMode = TapMode(selectsFirst = twoScreens, selectedKey = selectedKey)
            )
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `the focused cartridge is the selection, and X asks for its companion pack`() {
        show(listOf(alpha, beta))
        compose.onNodeWithText("Alpha").assertIsFocused()
        assertEquals(alpha, selected.last())
        compose.onNodeWithText("Alpha").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("Beta").assertIsFocused()
        assertEquals(beta, selected.last())
        compose.onNodeWithText("Beta").performKeyInput { pressKey(Key.ButtonX) }
        assertEquals(listOf(2L), packs)
    }

    @Test fun `a library without games selects nothing`() {
        show(emptyList())
        compose.waitForIdle()
        assertEquals(listOf<LibraryItem?>(null), selected)
    }

    @Test fun `on two screens the first tap selects and a tap on the selected card plays`() {
        show(listOf(alpha, beta), twoScreens = true)
        compose.onNodeWithText("Alpha").assertIsFocused()
        compose.onNodeWithText("Beta").performClick()
        assertEquals(beta, selected.last())
        assertTrue(played.isEmpty())
        compose.onNodeWithText("Beta").performClick()
        assertEquals(listOf(2L), played)
    }

    @Test fun `a tap that selects moves focus too, so a tap back on the old card selects rather than plays`() {
        show(listOf(alpha, beta), twoScreens = true)
        compose.onNodeWithText("Alpha").assertIsFocused()
        compose.onNodeWithText("Beta").performClick()
        compose.onNodeWithText("Beta").assertIsFocused()
        assertEquals(beta, selected.last())
        compose.onNodeWithText("Alpha").performClick()
        compose.onNodeWithText("Alpha").assertIsFocused()
        assertEquals(alpha, selected.last())
        assertTrue(played.isEmpty())
    }

    @Test fun `on one screen a tap plays`() {
        show(listOf(alpha, beta))
        compose.onNodeWithText("Beta").performClick()
        assertEquals(listOf(2L), played)
    }

    @Test fun `opening Folders tells the activity`() {
        show(listOf(alpha, beta))
        compose.onNodeWithText("Folders").performClick()
        compose.waitForIdle()
        assertEquals(1, foldersOpened)
    }
}
