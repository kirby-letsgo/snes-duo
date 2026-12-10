package com.kirbyletsgo.snesduo.ui.companion

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.companion.PackManifest
import com.kirbyletsgo.snesduo.packs.PACK_NONE
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Its own Robolectric sandbox (SDK 34; the window tests use the default): Compose's idling waits on every
 * composition in the sandbox, and the window tests' Presentations and activities share it otherwise.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CompanionPackScreenTest {
    @get:Rule val compose = createComposeRule()

    private val log = mutableListOf<String>()
    private val pack = PackManifest.parse(
        """{"id":"demo","name":"Demo","version":"1.0","formatVersion":3,"match":{"crc32":["00000001"]}}"""
    )

    /** The dialog's Delete: the one without the row button's description. */
    private fun isDialogButton(): SemanticsMatcher = !hasContentDescription("Delete Demo 1.0")

    private fun show(secondScreen: Boolean = true) = compose.setContent {
        MaterialTheme {
            CompanionPackScreen(
                title = "Game",
                choices = PackChoices(listOf(pack), emptyList(), emptyList()),
                packId = null,
                snackbar = SnackbarHostState(),
                actions = CompanionPackActions(
                    onSelect = { log += "select:$it" },
                    onImport = { log += "import" },
                    onDelete = { log += "delete:${it.value}" },
                    onBack = { log += "back" }
                ),
                secondScreen = secondScreen
            )
        }
    }

    @Test fun `with one screen the page says companions need a second one`() {
        show(secondScreen = false)
        compose.onNodeWithText(ONE_SCREEN_NOTE).assertExists()
    }

    @Test fun `with two screens it doesn't`() {
        show()
        compose.onNodeWithText(ONE_SCREEN_NOTE).assertDoesNotExist()
    }

    @Test fun `delete asks first, with Cancel focused, and cancelling keeps the pack`() {
        show()
        compose.onNodeWithContentDescription("Delete Demo 1.0").performClick()
        compose.onNodeWithText("Delete Demo 1.0?").assertExists()
        compose.onNodeWithText("Cancel").assertIsFocused()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Delete Demo 1.0?").assertDoesNotExist()
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `confirming deletes that pack`() {
        show()
        compose.onNodeWithContentDescription("Delete Demo 1.0").performClick()
        compose.onAllNodesWithText("Delete").filterToOne(isDialogButton()).performClick()
        assertEquals(listOf("delete:demo"), log)
    }

    @Test fun `rows select automatic, none or a pack, and import is offered`() {
        show()
        compose.onNodeWithText("No companion").performClick()
        compose.onNodeWithText("Demo 1.0").performClick()
        compose.onNodeWithText("Automatic (Demo)").performClick()
        compose.onNodeWithText("Import pack (.zip)…").performClick()
        assertEquals(listOf("select:$PACK_NONE", "select:demo", "select:null", "import"), log)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `the D-pad reaches Delete beside a row, and A on the dialog cancels`() {
        show()
        val row = compose.onNodeWithText("Demo 1.0")
        row.performSemanticsAction(SemanticsActions.RequestFocus)
        row.assertIsFocused()
        row.performKeyInput { pressKey(Key.DirectionRight) }
        val delete = compose.onNodeWithContentDescription("Delete Demo 1.0")
        delete.assertIsFocused()
        delete.performKeyInput { pressKey(Key.DirectionLeft) }
        row.assertIsFocused()
        row.performKeyInput { pressKey(Key.DirectionRight) }
        delete.performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithText("Delete Demo 1.0?").assertExists()
        val cancel = compose.onNodeWithText("Cancel")
        cancel.assertIsFocused()
        cancel.performKeyInput { pressKey(Key.ButtonA) }
        compose.onNodeWithText("Delete Demo 1.0?").assertDoesNotExist()
        assertEquals(emptyList<String>(), log)
    }
}
