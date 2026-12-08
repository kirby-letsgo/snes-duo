package com.kirbyletsgo.snesduo.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.kirbyletsgo.snesduo.achievements.RaAccount
import com.kirbyletsgo.snesduo.achievements.RaTexts
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RetroAchievementsScreenTest {
    @get:Rule val compose = createComposeRule()

    private var loggedOut = 0
    private val actions = RaSettingsActions(
        onLogIn = { _, _ -> },
        onLogOut = { loggedOut++ },
        onBack = {}
    )

    private fun show(account: RaAccount) = compose.setContent {
        MaterialTheme(colorScheme = darkColorScheme()) { RetroAchievementsScreen(account, actions) }
    }

    @Test fun `logged out, a Log in row and the privacy note`() {
        show(RaAccount.LoggedOut)
        compose.onNodeWithText("Log in").assertExists()
        compose.onNodeWithText(RaTexts.PRIVACY_NOTE).assertExists()
    }

    @Test fun `logged in, the account, its score and Log out`() {
        show(RaAccount.LoggedIn("tester", "Tester", 120))
        compose.onNodeWithText("Tester · 120 points").assertExists()
        compose.onNodeWithText("Log out").performClick()
        assertEquals(1, loggedOut)
    }

    @Test fun `a failed login says why`() {
        show(RaAccount.Failed(RaTexts.EXPIRED, canRetry = false))
        compose.onNodeWithText(RaTexts.EXPIRED).assertExists()
        compose.onNodeWithText("Log in").assertExists()
    }

    @Test fun `it says unlocks are casual and offers no hardcore`() {
        show(RaAccount.LoggedOut)
        compose.onNodeWithText(RaTexts.SOFTCORE_NOTE).assertExists()
        compose.onNodeWithText("Hardcore").assertDoesNotExist()
    }

    @Test fun `a gamepad user keeps focus from logged out through logging in to logged in`() {
        var account by mutableStateOf<RaAccount>(RaAccount.LoggedOut)
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { RetroAchievementsScreen(account, actions) }
        }
        compose.onNodeWithText("Log in").assertIsFocused()
        account = RaAccount.LoggingIn("tester")
        compose.onNodeWithText("Logging in").assertIsFocused()
        account = RaAccount.LoggedIn("tester", "Tester", 120)
        compose.onNodeWithText("Tester · 120 points").assertIsFocused()
    }

    @Test fun `the login dialog shows only a failure from while it is open`() {
        var account by mutableStateOf<RaAccount>(RaAccount.Failed(RaTexts.EXPIRED, canRetry = false))
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { RetroAchievementsScreen(account, actions) }
        }
        compose.onNodeWithText("Log in").performClick()
        compose.onNodeWithText("RetroAchievements account").assertExists()
        compose.onAllNodesWithText(RaTexts.EXPIRED).assertCountEquals(1) // the page's note; the dialog stays clean
        account = RaAccount.LoggingIn("tester")
        compose.waitForIdle()
        account = RaAccount.Failed(RaTexts.EXPIRED, canRetry = false) // a new failure, even with the same text
        compose.onAllNodesWithText(RaTexts.EXPIRED).assertCountEquals(2) // the page's note and the dialog
    }
}
