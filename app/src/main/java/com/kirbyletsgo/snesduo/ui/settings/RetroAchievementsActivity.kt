package com.kirbyletsgo.snesduo.ui.settings

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kirbyletsgo.snesduo.achievements.RaAccount
import com.kirbyletsgo.snesduo.achievements.RaTexts
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.library.shelf.HostsShelf

/**
 * Settings › RetroAchievements: what goes online and when, the account (log in with a user name and password, which
 * is exchanged for a stored token; log out). Achievements are casual (softcore) only.
 */
class RetroAchievementsActivity :
    ComponentActivity(),
    HostsShelf {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val client = graph.achievements
        client.restore() // only does anything with a stored login
        val actions = RaSettingsActions(
            onLogIn = client::logIn,
            onLogOut = client::logOut,
            onBack = ::finish
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val account by client.account.collectAsStateWithLifecycle()
                RetroAchievementsScreen(account, actions)
            }
        }
    }

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        ControllerNav.dispatch(event) { super.dispatchKeyEvent(it) }
}

class RaSettingsActions(val onLogIn: (String, String) -> Unit, val onLogOut: () -> Unit, val onBack: () -> Unit)

@Composable
fun RetroAchievementsScreen(account: RaAccount, actions: RaSettingsActions) {
    var showLogin by remember { mutableStateOf(false) }
    // The account when the dialog opened: its failure is old news, so the dialog shows only failures that come after.
    var accountWhenOpened by remember { mutableStateOf<RaAccount?>(null) }
    val initialFocus = remember { FocusRequester() }
    // Each account state has its own rows, so the focused row goes when the state's type changes (Log in becomes
    // Logging in, then Account): focus the first row again, or a gamepad user is left with nothing focused. Also when
    // the dialog closes, so focus comes back to the page.
    LaunchedEffect(account::class, showLogin) {
        if (!showLogin) {
            withFrameNanos {} // the lazy list lays out its rows first, so the focus target exists
            initialFocus.requestFocus()
        }
    }
    LaunchedEffect(account) { if (account is RaAccount.LoggedIn) showLogin = false }
    SettingsScaffold("RetroAchievements", actions.onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item { NoteText(RaTexts.PRIVACY_NOTE) }
            item { SectionHeader("Account") }
            val openLogin = {
                accountWhenOpened = account
                showLogin = true
            }
            accountItems(account, Modifier.focusRequester(initialFocus), openLogin, actions.onLogOut)
            item { NoteText(RaTexts.SOFTCORE_NOTE) }
        }
    }
    if (showLogin) {
        AccountLoginDialog(
            title = "RetroAchievements account",
            busy = account is RaAccount.LoggingIn,
            error = (account as? RaAccount.Failed)?.takeIf { it !== accountWhenOpened }?.message,
            onLogIn = actions.onLogIn,
            onDismiss = { showLogin = false }
        )
    }
}

private fun LazyListScope.accountItems(account: RaAccount, focus: Modifier, onLogIn: () -> Unit, onLogOut: () -> Unit) {
    when (account) {
        is RaAccount.LoggedIn -> {
            item { ValueRow("Account", "${account.displayName} · ${account.score} points", focus) {} }
            item { LinkRow("Log out", onClick = onLogOut) }
        }
        is RaAccount.LoggingIn -> item { ValueRow("Logging in", account.user, focus) {} }
        is RaAccount.Failed -> {
            item { LinkRow("Log in", focus, onLogIn) }
            item { NoteText(account.message) }
        }
        RaAccount.LoggedOut -> item { LinkRow("Log in", focus, onLogIn) }
    }
}
