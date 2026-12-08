package com.kirbyletsgo.snesduo.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.kirbyletsgo.snesduo.artwork.ScrapeProgress
import com.kirbyletsgo.snesduo.settings.GlobalSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w832dp-h468dp-mdpi")
class ScrapingSectionTest {
    @get:Rule val compose = createComposeRule()

    private val settingsActions = SettingsActions({}, {}, {}, {}, {}, {}, {}, {})
    private val scrapingActions = ScrapingActions({}, {}, {}, {}, {}, {})

    private fun show(screenScraper: Boolean, settings: GlobalSettings = GlobalSettings(), folderError: String? = null) {
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                SettingsScreen(
                    settings,
                    settingsActions,
                    ScrapingUi(screenScraper, null, ScrapeProgress(), scrapingActions, folderError)
                )
            }
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Artwork folder"))
    }

    @Test fun `without developer credentials ScreenScraper isn't mentioned`() {
        show(screenScraper = false, GlobalSettings(artworkFolder = "content://art", artworkFolderName = "thumbs"))
        compose.onNodeWithText("thumbs").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Scrape library"))
        compose.onNodeWithText("ScreenScraper account").assertDoesNotExist()
        compose.onNodeWithText("ScreenScraper", substring = true).assertDoesNotExist()
    }

    @Test fun `with them the account row shows`() {
        show(screenScraper = true)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("ScreenScraper account"))
        compose.onNodeWithText("Not logged in").assertExists()
    }

    @Test fun `nothing to scrape from says so`() {
        show(screenScraper = false)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(ScrapingTexts.NOTHING_TO_SCRAPE))
        compose.onNodeWithText("Scrape library").assertDoesNotExist()
    }

    @Test fun `a folder whose access couldn't be kept says so`() {
        show(screenScraper = false, folderError = ScrapingTexts.FOLDER_NOT_GRANTED)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(ScrapingTexts.FOLDER_NOT_GRANTED))
        compose.onNodeWithText(ScrapingTexts.FOLDER_NOT_GRANTED).assertExists()
    }

    @Test fun `summaries`() {
        assertNull(ScrapingTexts.summary(ScrapeProgress()))
        assertEquals(ScrapingTexts.NOTHING_LEFT, ScrapingTexts.summary(ScrapeProgress(ran = true)))
        assertEquals(
            "Stopped: Couldn't read the artwork folder.",
            ScrapingTexts.summary(ScrapeProgress(ran = true, stopReason = "Couldn't read the artwork folder"))
        )
        assertEquals(
            "Found 3 of 10. 2 not found. 1 failed. Stopped: Today's ScreenScraper quota is used up. " +
                "Try again tomorrow.",
            ScrapingTexts.summary(
                ScrapeProgress(
                    ran = true,
                    done = 6,
                    total = 10,
                    found = 3,
                    notFound = 2,
                    failed = 1,
                    stopReason = "Today's ScreenScraper quota is used up. Try again tomorrow"
                )
            )
        )
        assertEquals(
            "Found 1 of 4. Stopped. Scrape library again to continue.",
            ScrapingTexts.summary(ScrapeProgress(ran = true, done = 1, total = 4, found = 1, cancelled = true))
        )
        assertEquals("Stop scraping (2 of 9)", ScrapingTexts.stopLabel(ScrapeProgress(done = 2, total = 9)))
    }
}
