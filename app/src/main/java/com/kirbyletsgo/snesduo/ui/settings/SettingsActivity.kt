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
import kotlinx.coroutines.launch

/** Settings: global video defaults, fast-forward speed, rewind, and the way to the Controls page. */
class SettingsActivity : ComponentActivity() {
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

class SettingsActions(
    val onAspect: (AspectMode) -> Unit,
    val onIntegerScale: (Boolean) -> Unit,
    val onFfSpeed: (Int) -> Unit,
    val onRewind: (Boolean) -> Unit,
    val onRewindBuffer: (Int) -> Unit,
    val onControls: () -> Unit,
    val onBack: () -> Unit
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
            item { NoteText(REWIND_BUFFER_NOTE) }
            items(GlobalSettings.REWIND_BUFFER_SIZES_MB) { mb ->
                RadioRow("$mb MB", selected = settings.rewindBufferMb == mb) { actions.onRewindBuffer(mb) }
            }
            item { SectionHeader("Controller") }
            item { LinkRow("Button mapping and hotkeys", onClick = actions.onControls) }
        }
    }
}

/** Measured on the 8 target games: one snapshot every 4 frames takes about 3–11 KB. */
private const val REWIND_BUFFER_NOTE = "Hold the rewind button (L2 unless remapped) to go back in time. " +
    "Memory for the history: 64 MB keeps roughly 7 to 25 minutes, depending on the game."
