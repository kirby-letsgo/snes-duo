package com.kirbyletsgo.snesduo

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.kirbyletsgo.snesduo.launch.LaunchErrors
import com.kirbyletsgo.snesduo.launch.LaunchTarget
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.player.LaunchDecision
import com.kirbyletsgo.snesduo.player.PlayerActivity
import com.kirbyletsgo.snesduo.player.RunningGame
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.DoublePress
import com.kirbyletsgo.snesduo.ui.companion.CompanionPackActivity
import com.kirbyletsgo.snesduo.ui.cover.CoverActivity
import com.kirbyletsgo.snesduo.ui.library.CoverOfferDialog
import com.kirbyletsgo.snesduo.ui.library.LibraryActions
import com.kirbyletsgo.snesduo.ui.library.LibraryApp
import com.kirbyletsgo.snesduo.ui.library.LibraryViewModel
import com.kirbyletsgo.snesduo.ui.library.SwitchGameDialog
import com.kirbyletsgo.snesduo.ui.library.TapMode
import com.kirbyletsgo.snesduo.ui.library.shelf.HostsShelf
import com.kirbyletsgo.snesduo.ui.settings.GameSettingsActivity
import com.kirbyletsgo.snesduo.ui.settings.SettingsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The library: ROM folders, the cartridge grid, and starting games (one at a time). */
class MainActivity :
    ComponentActivity(),
    HostsShelf {
    override val drivesChooser = true

    private val viewModel: LibraryViewModel by viewModels()
    private var launching by mutableStateOf(false)
    private var idleTimeouts = 0
    private var pendingSwitch by mutableStateOf<Pair<RunningGame, GameEntity>?>(null)

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) viewModel.addFolder(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val actions = LibraryActions(
            onPlay = ::play,
            onAddFolder = { pickFolder.launch(null) },
            onRemoveFolder = viewModel::removeFolder,
            onRescan = viewModel::rescan,
            onGameSettings = { startActivity(GameSettingsActivity.intent(this, it.crc32, it.title)) },
            onCompanionPack = ::openCompanionPack,
            onSettings = { startActivity(Intent(this, SettingsActivity::class.java)) },
            onSelect = graph.shelf::select,
            onFolders = graph.shelf::closeChooser,
            onCover = { startActivity(CoverActivity.intent(this, it.crc32)) },
            onLibraryEmpty = { graph.shelf.ui.emptyLibrary = it }
        )
        // B (BACK) on the library leaves the app only when pressed twice: one press is too easy to make by mistake.
        // Registered before the content, so the Folders page's own BackHandler still goes first.
        val exit = DoublePress()
        onBackPressedDispatcher.addCallback(this) {
            if (exit.press()) {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed() // Android's own back behaviour for the app's root
                isEnabled = true
            } else {
                viewModel.showMessage(PRESS_AGAIN_TO_EXIT)
            }
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val state by viewModel.state.collectAsStateWithLifecycle()
                val shelf = graph.shelf.ui
                LibraryApp(
                    state,
                    viewModel.messages,
                    launching,
                    actions,
                    TapMode(selectsFirst = shelf.onScreen, selectedKey = shelf.selection?.key)
                )
                val coverOffer by viewModel.coverOffer.collectAsStateWithLifecycle()
                val offer = coverOffer
                if (offer != null && pendingSwitch == null) {
                    CoverOfferDialog(offer, graph.hasScreenScraper, viewModel::answerCoverOffer)
                }
                pendingSwitch?.let { (current, next) ->
                    SwitchGameDialog(
                        current = current,
                        next = next,
                        onConfirm = {
                            pendingSwitch = null
                            graph.sessions.requestQuit()
                            startGame(next)
                        },
                        onDismiss = { pendingSwitch = null }
                    )
                }
            }
        }
    }

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    // The shelf's chooser goes first: its window on the second screen can't take focus, so its keys arrive here.
    // Gamepad buttons nothing handled are swallowed: Android's default key map would turn them into BACK (closing a
    // page or the app), DPAD_CENTER (pressing the focused button, e.g. Remove) or MENU.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        graph.shelf.onKey(event) || ControllerNav.dispatch(event) { super.dispatchKeyEvent(it) }

    private fun play(game: GameEntity) {
        if (launching) return
        when (val decision = graph.sessions.decide(game.crc32)) {
            LaunchDecision.Start -> startGame(game)
            LaunchDecision.BringForward -> startActivity(PlayerActivity.bringForward(this))
            is LaunchDecision.Switch -> pendingSwitch = decision.current to game
        }
    }

    /** ⋮ › Companion pack or X: on two screens the chooser opens there and the controller drives it. */
    private fun openCompanionPack(game: GameEntity) {
        if (!graph.shelf.openChooser(game)) startActivity(CompanionPackActivity.intent(this, game.crc32, game.title))
    }

    /** Waits for any closing game to finish saving, stages [game], and starts the player. */
    private fun startGame(game: GameEntity) {
        launching = true
        lifecycleScope.launch {
            // No shelf while the game is prepared, even while a previous game's session ends. If this fails, times
            // out or is cancelled, the shelf comes back; once the player owns the session, the session keeps it closed.
            graph.shelf.whileGameStarts { prepareAndStart(game) }
        }
    }

    private suspend fun prepareAndStart(game: GameEntity) {
        // Longer than EmuThread's 8 s wait for the core, so a slow save isn't mistaken for a hang.
        if (!graph.sessions.awaitIdle(IDLE_TIMEOUT_MS)) {
            // Its thread still holds the process-wide core; a new player couldn't start.
            Log.w(TAG, "Previous game didn't finish closing")
            launching = false
            idleTimeouts++
            viewModel.showMessage(
                if (idleTimeouts == 1) {
                    "Still saving the previous game — try again in a moment."
                } else {
                    "The previous game isn't responding — restart SNES Duo."
                }
            )
            return
        }
        idleTimeouts = 0
        val result = withContext(Dispatchers.IO) {
            runCatching { graph.launcher.prepare(game.fileUri, game.fileName, game.title) }
        }
        launching = false
        result
            .onSuccess(::startPlayer)
            .onFailure {
                Log.w(TAG, "Couldn't stage ${game.fileName}", it)
                viewModel.showMessage(LaunchErrors.prepareFailed(game.title, it))
            }
    }

    /**
     * Reserves the session before starting the player, so from this moment a second tap brings this game forward
     * (or asks to switch) instead of starting a second player.
     */
    private fun startPlayer(target: LaunchTarget) {
        val token = graph.sessions.reserve(RunningGame(target.crc32, target.title))
        if (token == null) {
            viewModel.showMessage("Another game is already running") // its session keeps the shelf closed
            return
        }
        // The game's companion may open on the shelf's display. Mark the session now rather than wait for the
        // collector, so the shelf stays closed when whileGameStarts clears "starting" right after this returns.
        graph.shelf.setGameRunning(true)
        try {
            startActivity(PlayerActivity.intent(this, target, token))
        } catch (
            @Suppress("TooGenericExceptionCaught") e: RuntimeException
        ) {
            graph.sessions.end(token)
            graph.shelf.setGameRunning(false)
            Log.w(TAG, "Couldn't start the player", e)
            viewModel.showMessage(LaunchErrors.PLAYER_FAILED)
        }
    }

    private companion object {
        const val TAG = "Library"
        const val IDLE_TIMEOUT_MS = 10_000L
        const val PRESS_AGAIN_TO_EXIT = "Press B again to exit"
    }
}
