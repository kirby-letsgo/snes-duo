package com.kirbyletsgo.snesduo.ui.settings

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.player.AspectMode
import com.kirbyletsgo.snesduo.settings.GlobalSettings
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.library.shelf.HostsShelf
import kotlinx.coroutines.launch

/**
 * Settings: global video defaults, fast-forward speed, rewind, the way to the Controls page, RetroAchievements, and
 * whether companion packs may change games.
 */
class SettingsActivity :
    ComponentActivity(),
    HostsShelf {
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
            onPacksCanWrite = { graph.writes.launch { repo.setPacksCanWrite(it) } },
            onBack = ::finish
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                // Nothing is drawn until the saved settings arrive, so initial focus lands on the selected row.
                val settings by repo.settings.collectAsStateWithLifecycle(initialValue = null)
                settings?.let { SettingsScreen(it, actions) }
            }
        }
    }

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    // Gamepad buttons nothing handled are swallowed: Android's default key map would turn them into BACK.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        ControllerNav.dispatch(event) { super.dispatchKeyEvent(it) }
}

@Suppress("LongParameterList") // one callback per settings row (9 with RetroAchievements); all named at the call site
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
    val onRetroAchievements: () -> Unit = {}
)

@Composable
fun SettingsScreen(settings: GlobalSettings, actions: SettingsActions) {
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { initialFocus.requestFocus() }
    SettingsScaffold("Settings", actions.onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item { NoteText(NEXT_LAUNCH_NOTE) }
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
        "game. Change your answer in the game's settings."

private const val REWIND_BASE_MB = 64
private const val REWIND_MINUTES_LOW_64 = 7
private const val REWIND_MINUTES_HIGH_64 = 25
