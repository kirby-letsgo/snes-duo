package com.kirbyletsgo.snesduo.ui.settings

import android.app.Application
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w832dp-h468dp-mdpi")
class CreditsActivityTest {
    @get:Rule val compose = createAndroidComposeRule<CreditsActivity>()

    @Test fun `bsnes's license comes from the bundled asset`() {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("bsnes"))
        compose.onNodeWithText("bsnes").performClick()
        compose.waitUntil(LOAD_TIMEOUT_MS) {
            compose.onAllNodesWithText("bsnes - Super Nintendo emulator").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val LOAD_TIMEOUT_MS = 5_000L
    }
}
