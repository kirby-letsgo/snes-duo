package com.kirbyletsgo.snesduo.ui.settings

import android.annotation.SuppressLint
import android.content.Context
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
import com.kirbyletsgo.snesduo.library.db.GameSettingsEntity
import com.kirbyletsgo.snesduo.player.AspectMode
import com.kirbyletsgo.snesduo.settings.GlobalSettings
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.companion.CompanionPackActivity
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * ⋮ › Game settings: this game's aspect and integer-scaling overrides, or "Use default" (the global setting), and
 * the way to its companion pack (the controller path: Y › Game settings › Companion pack).
 */
class GameSettingsActivity : ComponentActivity() {
    /** Wraps a possibly-null row, so "not loaded yet" and "no overrides saved" differ. */
    private class Loaded(val row: GameSettingsEntity?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!intent.hasExtra(EXTRA_CRC)) {
            finish()
            return
        }
        val crc = intent.getLongExtra(EXTRA_CRC, 0L)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val store = graph.gameSettings
        val repo = graph.settings
        val actions = GameSettingsActions(
            onAspect = { graph.writes.launch { store.setAspect(crc, it) } },
            onIntegerScale = { graph.writes.launch { store.setIntegerScale(crc, it) } },
            onCompanionPack = { startActivity(CompanionPackActivity.intent(this, crc, title)) },
            onBack = ::finish
        )
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val global by repo.settings.collectAsStateWithLifecycle(initialValue = null)
                val loaded by remember { store.observe(crc).map { Loaded(it) } }
                    .collectAsStateWithLifecycle(initialValue = null)
                val g = global
                val l = loaded
                if (g != null && l != null) GameSettingsScreen(title, g, l.row, actions)
            }
        }
    }

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    // Gamepad buttons nothing handled are swallowed: Android's default key map would turn them into BACK.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        ControllerNav.dispatch(event) { super.dispatchKeyEvent(it) }

    companion object {
        private const val EXTRA_CRC = "crc32"
        private const val EXTRA_TITLE = "title"

        fun intent(context: Context, crc32: Long, title: String): Intent =
            Intent(context, GameSettingsActivity::class.java).putExtra(EXTRA_CRC, crc32).putExtra(EXTRA_TITLE, title)
    }
}

class GameSettingsActions(
    val onAspect: (AspectMode?) -> Unit,
    val onIntegerScale: (Boolean?) -> Unit,
    val onCompanionPack: () -> Unit,
    val onBack: () -> Unit
)

@Composable
fun GameSettingsScreen(title: String, global: GlobalSettings, game: GameSettingsEntity?, actions: GameSettingsActions) {
    val aspect = AspectMode.fromName(game?.aspect)
    val integer = game?.integerScale
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { initialFocus.requestFocus() }
    SettingsScaffold(title, actions.onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item { NoteText(NEXT_LAUNCH_NOTE) }
            item { SectionHeader("Aspect") }
            item {
                val focus = if (aspect == null) Modifier.focusRequester(initialFocus) else Modifier
                RadioRow("Use default (${global.aspect.label})", selected = aspect == null, modifier = focus) {
                    actions.onAspect(null)
                }
            }
            items(AspectMode.entries) { mode ->
                val focus = if (aspect == mode) Modifier.focusRequester(initialFocus) else Modifier
                RadioRow(mode.label, selected = aspect == mode, modifier = focus) { actions.onAspect(mode) }
            }
            item { SectionHeader("Integer scaling") }
            item {
                val globalText = if (global.integerScale) "On" else "Off"
                RadioRow("Use default ($globalText)", selected = integer == null) { actions.onIntegerScale(null) }
            }
            item { RadioRow("On", selected = integer == true) { actions.onIntegerScale(true) } }
            item { RadioRow("Off", selected = integer == false) { actions.onIntegerScale(false) } }
            item { SectionHeader("Companion") }
            item { LinkRow("Companion pack", onClick = actions.onCompanionPack) }
        }
    }
}
