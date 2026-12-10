package com.kirbyletsgo.snesduo.ui.settings

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.lifecycle.lifecycleScope
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.library.artwork.ScreenScraperClient
import com.kirbyletsgo.snesduo.library.artwork.SsFailure
import com.kirbyletsgo.snesduo.library.artwork.SsResult
import com.kirbyletsgo.snesduo.library.artwork.SsUser
import com.kirbyletsgo.snesduo.library.scan.SafGrants
import com.kirbyletsgo.snesduo.player.AspectMode
import com.kirbyletsgo.snesduo.settings.GlobalSettings
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.library.shelf.HostsShelf
import java.io.IOException
import java.security.GeneralSecurityException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings: global video defaults, fast-forward speed, rewind, the way to the Controls page, RetroAchievements,
 * whether companion packs may change games, cover art, and About (credits & licenses).
 */
class SettingsActivity :
    ComponentActivity(),
    HostsShelf {
    private var showLogin by mutableStateOf(false)
    private var loginBusy by mutableStateOf(false)
    private var loginError by mutableStateOf<String?>(null)
    private var artworkError by mutableStateOf<String?>(null)

    private val pickArtworkFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) graph.writes.launch { setArtworkFolder(uri) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = graph.settings
        // Written through the app scope so a change made just before leaving the page still lands.
        val actions = SettingsActions(
            onAspect = { graph.writes.launch { repo.setAspect(it) } },
            onIntegerScale = { graph.writes.launch { repo.setIntegerScale(it) } },
            onFfSpeed = { graph.writes.launch { repo.setFfSpeed(it) } },
            onRewind = { graph.writes.launch { repo.setRewind(it) } },
            onRewindBuffer = { graph.writes.launch { repo.setRewindBufferMb(it) } },
            onControls = { startActivity(Intent(this, ControlsActivity::class.java)) },
            onRetroAchievements = { startActivity(Intent(this, RetroAchievementsActivity::class.java)) },
            onCredits = { startActivity(Intent(this, CreditsActivity::class.java)) },
            onPacksCanWrite = { graph.writes.launch { repo.setPacksCanWrite(it) } },
            onBack = ::finish
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                // Nothing is drawn until the saved settings arrive, so initial focus lands on the selected row.
                val settings by repo.settings.collectAsStateWithLifecycle(initialValue = null)
                val scrape by graph.libraryScrape.progress.collectAsStateWithLifecycle()
                val login by graph.scraperLogin.user.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) { withContext(Dispatchers.IO) { graph.scraperLogin.load() } }
                settings?.let { s ->
                    val scraping =
                        ScrapingUi(graph.hasScreenScraper, login?.ssid, scrape, scrapingActions(s), artworkError)
                    SettingsScreen(s, actions, scraping)
                }
                if (showLogin) {
                    AccountLoginDialog("ScreenScraper account", loginBusy, loginError, ::logIn) { showLogin = false }
                }
            }
        }
    }

    private fun scrapingActions(settings: GlobalSettings) = ScrapingActions(
        onPickFolder = { pickArtworkFolder.launch(null) },
        onClearFolder = { settings.artworkFolder?.let(::clearArtworkFolder) },
        onAccount = {
            loginError = null
            showLogin = true
        },
        onLogOut = { graph.writes.launch(Dispatchers.IO) { graph.scraperLogin.clear() } },
        onScrape = { graph.libraryScrape.start() },
        onStop = { graph.libraryScrape.cancel() }
    )

    /** Uses [uri] as the artwork folder; the previous one's read grant goes unless something still uses it. */
    private suspend fun setArtworkFolder(uri: Uri) {
        val previous = graph.settings.current().artworkFolder
        val name = try {
            withContext(Dispatchers.IO) {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                graph.romSource.folderName(uri)
            }
        } catch (ignored: SecurityException) {
            // The picker's grant can't be kept (some providers refuse persistable grants): say so, keep the old one.
            artworkError = ScrapingTexts.FOLDER_NOT_GRANTED
            return
        }
        artworkError = null
        graph.settings.setArtworkFolder(uri.toString(), name)
        previous?.let { releaseArtworkGrant(it) }
    }

    private fun clearArtworkFolder(uri: String) {
        artworkError = null
        graph.writes.launch {
            graph.settings.setArtworkFolder(null, null)
            releaseArtworkGrant(uri)
        }
    }

    /** Releases an old artwork folder's grant unless a ROM folder or the current artwork folder has the same URI. */
    private suspend fun releaseArtworkGrant(uri: String) = withContext(Dispatchers.IO) {
        val stillConfigured = graph.database.library().folders().map { it.uri } +
            listOfNotNull(graph.settings.current().artworkFolder)
        if (SafGrants.mayRelease(uri, stillConfigured)) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            runCatching { contentResolver.releasePersistableUriPermission(Uri.parse(uri), flags) }
        }
    }

    /** Checks the login with ScreenScraper before keeping it (encrypted). */
    private fun logIn(name: String, password: String) {
        val client = graph.screenScraper ?: return
        loginBusy = true
        loginError = null
        lifecycleScope.launch {
            try {
                loginError = checkAndSave(client, SsUser(name, password))
                if (loginError == null) showLogin = false
            } finally {
                loginBusy = false
            }
        }
    }

    /** Checks the login, then keeps it encrypted; returns the error to show in the dialog, or null. */
    @Suppress("TooGenericExceptionCaught") // a Keystore or disk failure is shown in the dialog, never a crash
    private suspend fun checkAndSave(client: ScreenScraperClient, user: SsUser): String? = try {
        when (val result = withContext(Dispatchers.IO) { client.checkLogin(user) }) {
            is SsResult.Ok -> {
                withContext(Dispatchers.IO) { graph.scraperLogin.save(user) }
                null
            }
            is SsResult.Failed -> result.reason.message
            SsResult.NotFound -> SsFailure.LOGIN.message
        }
    } catch (e: CancellationException) {
        throw e
    } catch (ignored: IOException) {
        ScrapingTexts.LOGIN_NOT_SAVED
    } catch (ignored: GeneralSecurityException) {
        ScrapingTexts.LOGIN_NOT_SAVED
    } catch (ignored: RuntimeException) {
        ScrapingTexts.LOGIN_NOT_SAVED
    }

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    // Gamepad buttons nothing handled are swallowed: Android's default key map would turn them into BACK.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        ControllerNav.dispatch(event) { super.dispatchKeyEvent(it) }
}

@Suppress("LongParameterList") // one callback per settings row (10 now); all named at the call site
class SettingsActions(
    val onAspect: (AspectMode) -> Unit,
    val onIntegerScale: (Boolean) -> Unit,
    val onFfSpeed: (Int) -> Unit,
    val onRewind: (Boolean) -> Unit,
    val onRewindBuffer: (Int) -> Unit,
    val onControls: () -> Unit,
    val onPacksCanWrite: (Boolean) -> Unit,
    val onBack: () -> Unit,
    /** Last and defaulted, so positional callers (Plan 7's tests) keep compiling. */
    val onRetroAchievements: () -> Unit = {},
    /** Settings › About › Credits & licenses (Plan 8); last and defaulted for the same reason. */
    val onCredits: () -> Unit = {}
)

@Composable
fun SettingsScreen(settings: GlobalSettings, actions: SettingsActions, scraping: ScrapingUi? = null) {
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos {} // the lazy list lays out its rows first, so the focus target exists
        initialFocus.requestFocus()
    }
    SettingsScaffold("Settings", actions.onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item { NoteText(SETTINGS_APPLY_NOTE) }
            item { SectionHeader("Video (default for every game)") }
            items(AspectMode.entries) { mode ->
                val focus = if (settings.aspect == mode) Modifier.focusRequester(initialFocus) else Modifier
                RadioRow(mode.label, selected = settings.aspect == mode, modifier = focus) { actions.onAspect(mode) }
            }
            item { SwitchRow("Integer scaling", settings.integerScale, actions.onIntegerScale) }
            item { SectionHeader("Fast-forward speed") }
            items(GlobalSettings.FF_SPEEDS.toList()) { speed ->
                RadioRow("$speed×", selected = settings.ffSpeed == speed) { actions.onFfSpeed(speed) }
            }
            item { SectionHeader("Rewind") }
            item { SwitchRow("Rewind", settings.rewind, actions.onRewind) }
            item { NoteText(rewindBufferNote(settings.rewindBufferMb), enabled = settings.rewind) }
            item { SubLabel("History size", enabled = settings.rewind) }
            // Off: greyed out and unfocusable, so the D-pad skips them; the chosen size is kept for later.
            items(GlobalSettings.REWIND_BUFFER_SIZES_MB) { mb ->
                RadioRow("$mb MB", selected = settings.rewindBufferMb == mb, enabled = settings.rewind) {
                    actions.onRewindBuffer(mb)
                }
            }
            item { SectionHeader("Controller") }
            item { LinkRow("Button mapping and hotkeys", onClick = actions.onControls) }
            item { SectionHeader("RetroAchievements") }
            item { LinkRow("Account", onClick = actions.onRetroAchievements) }
            item { SectionHeader("Companion packs") }
            item { SwitchRow("Packs can change games", settings.packsCanWrite, actions.onPacksCanWrite) }
            item { NoteText(PACKS_CAN_WRITE_NOTE) }
            if (scraping != null) scrapingSection(settings, scraping)
            item { SectionHeader("About") }
            item { LinkRow("Credits & licenses", onClick = actions.onCredits) }
        }
    }
}

/**
 * Explains rewind and how far back [mb] of history reaches. Measured on the 8 target games (one snapshot every 4
 * frames takes about 3–11 KB), 64 MB keeps 7 to 25 minutes; other sizes scale in proportion, rounded.
 */
internal fun rewindBufferNote(mb: Int): String {
    val low = (REWIND_MINUTES_LOW_64 * mb + REWIND_BASE_MB / 2) / REWIND_BASE_MB
    val high = (REWIND_MINUTES_HIGH_64 * mb + REWIND_BASE_MB / 2) / REWIND_BASE_MB
    return "Hold the rewind button (L2 unless remapped) to go back in time. " +
        "$mb MB of history keeps roughly $low to $high minutes, depending on the game."
}

internal const val PACKS_CAN_WRITE_NOTE =
    "Lets packs that ask for it change game memory from a tap (for example, to equip an item). " +
        "You're asked once per pack and game, and a safety save state is made before a pack first changes the " +
        "game. Change your answer in the game's settings. Applies at once, also to a running game."

/** Video, fast-forward, rewind and controls wait for the next game; packs and cover art don't. */
internal const val SETTINGS_APPLY_NOTE = "Most changes apply the next time a game starts."

private const val REWIND_BASE_MB = 64
private const val REWIND_MINUTES_LOW_64 = 7
private const val REWIND_MINUTES_HIGH_64 = 25
