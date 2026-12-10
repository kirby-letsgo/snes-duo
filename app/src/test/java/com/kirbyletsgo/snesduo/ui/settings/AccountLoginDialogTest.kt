package com.kirbyletsgo.snesduo.ui.settings

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AccountLoginDialogTest {
    @get:Rule val compose = createComposeRule()

    private val logins = mutableListOf<Pair<String, String>>()

    private fun show(busy: Boolean = false) = compose.setContent {
        MaterialTheme(colorScheme = darkColorScheme()) {
            AccountLoginDialog("RetroAchievements", busy, null, { name, password -> logins += name to password }) {}
        }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    @Test fun `the user name field has focus first and Log in waits for both fields`() {
        show()
        compose.waitForIdle()
        field("User name").assertIsFocused()
        compose.onNodeWithText("Log in").assertIsNotEnabled()
        field("User name").performTextInput("  tester ")
        compose.onNodeWithText("Log in").assertIsNotEnabled()
        field("Password").performTextInput("secret")
        compose.onNodeWithText("Log in").assertIsEnabled().performClick()
        assertEquals(listOf("tester" to "secret"), logins)
    }

    @Test fun `blank fields or a check under way can't log in`() {
        assertFalse(canLogIn("", "secret", busy = false))
        assertFalse(canLogIn("tester", "   ", busy = false))
        assertFalse(canLogIn("tester", "secret", busy = true))
        assertTrue(canLogIn("tester", "secret", busy = false))
    }
}
