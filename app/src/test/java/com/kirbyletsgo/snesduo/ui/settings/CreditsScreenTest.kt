package com.kirbyletsgo.snesduo.ui.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import com.kirbyletsgo.snesduo.settings.GlobalSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w832dp-h468dp-mdpi")
class CreditsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<String>()
    private var backs = 0
    private val actions = CreditsActions(
        loadLicense = { file ->
            opened += file
            "First line\nwrapped here.\n\nSecond paragraph of $file."
        },
        onBack = { backs++ }
    )

    private fun show() = compose.setContent {
        MaterialTheme(colorScheme = darkColorScheme()) { CreditsScreen("1.2.3", actions) }
    }

    private fun scrollTo(text: String) = compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))

    @Test fun `the version, the source-code offer and the no-games note`() {
        show()
        compose.onNodeWithText(CreditsTexts.about("1.2.3")).assertExists()
        compose.onNodeWithText(CreditsTexts.NO_GAMES).assertExists()
    }

    @Test fun `every software credit shows its license`() {
        show()
        for (credit in Credits.software) {
            scrollTo(credit.name)
            compose.onNode(hasText(credit.name) and hasText(checkNotNull(credit.license))).assertExists()
        }
    }

    @Test fun `a software row opens its license, and back returns to the list`() {
        show()
        scrollTo("bsnes")
        compose.onNodeWithText("bsnes").performClick()
        compose.onNodeWithText("First line wrapped here.").assertExists()
        compose.onNodeWithText("Second paragraph of bsnes.txt.").assertExists()
        assertEquals(listOf("bsnes.txt"), opened)

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Second paragraph of bsnes.txt.").assertDoesNotExist()
        compose.onNodeWithText("bsnes").assertIsFocused() // the merged row: focus is back on the row that opened
        assertEquals(0, backs) // back closed the license, not the page
    }

    @Test fun `blargg's notice comes before the LGPL text`() {
        show()
        scrollTo("SPC_DSP and snes_ntsc")
        compose.onNodeWithText("SPC_DSP and snes_ntsc").performClick()
        compose.onNodeWithText("Second paragraph of LGPL-2.1.txt.").assertExists()
        assertEquals(listOf("blargg.txt", "LGPL-2.1.txt"), opened)
    }

    @Test fun `D-pad up from the first software row reaches the top notes`() {
        show()
        compose.onNodeWithText(Credits.software.first().name).assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionUp) }
        compose.onNodeWithText(CreditsTexts.about("1.2.3")).assertIsDisplayed()
        compose.onNode(hasAnyDescendant(hasText(CreditsTexts.about("1.2.3"))) and isFocused()).assertExists()
    }

    @Test fun `back on the list leaves the page`() {
        show()
        compose.onNode(hasText("Back") and hasClickAction()).performClick() // the top bar's button, not the B hint
        assertEquals(1, backs)
    }

    @Test fun `thanks name RetroAchievements, ScreenScraper and the pack research`() {
        show()
        for (credit in Credits.thanks + Credits.research) {
            scrollTo(credit.name)
            compose.onNodeWithText(credit.name).assertExists()
        }
    }

    @Test fun `Settings has an About section that opens the credits`() {
        var credits = 0
        val settingsActions = SettingsActions({}, {}, {}, {}, {}, {}, {}, {}, onCredits = { credits++ })
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { SettingsScreen(GlobalSettings(), settingsActions) }
        }
        scrollTo("Credits & licenses")
        compose.onNodeWithText("About").assertExists()
        compose.onNodeWithText("Credits & licenses").performClick()
        assertEquals(1, credits)
    }
}
