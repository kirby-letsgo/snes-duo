package com.kirbyletsgo.snesduo.achievements

import com.kirbyletsgo.snesduo.player.AchievementRuntime
import com.kirbyletsgo.snesduo.player.menu.RaMenu
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the running game's achievements are doing. */
sealed interface RaGameState {
    data object Loading : RaGameState

    data class Ready(val gameId: Int, val title: String) : RaGameState

    /** No achievements this session; [reason] was shown. */
    data class Unavailable(val reason: String) : RaGameState
}

/**
 * One game's RetroAchievements session (softcore only), driven by GameSession on the emulation thread
 * ([AchievementRuntime]). Events reach [onEvent] from [RaClient] on whichever thread made the native call, with the
 * native lock held, so nothing here calls [native] from an event or from [onProgressRestored]: the reset rcheevos
 * needs after older memory comes back waits for the emulation thread's next frame or idle ([applyPending]).
 */
class RaSession internal constructor(private val client: RaClient, private val native: RaNative) : AchievementRuntime {
    private val gameState = MutableStateFlow<RaGameState>(RaGameState.Loading)
    val state: StateFlow<RaGameState> = gameState.asStateFlow()

    /** Popups and indicators for the game screen. */
    val overlay = RaOverlayModel()

    @Volatile private var restored = false

    /** The rich presence line, refreshed on the emulation thread (computing it evaluates the script). */
    @Volatile private var presence = ""

    private var framesToPresence = 0 // emulation thread only

    private val started = AtomicBoolean(false)

    private val closed = AtomicBoolean(false)

    override fun start(romPath: String) {
        started.set(true)
        client.attach(this)
        native.attachMemory(true)
        if (!native.loadGame(romPath)) unavailable(RaTexts.CANT_READ_ROM)
    }

    override fun afterFrame() {
        applyPending()
        native.doFrame()
        if (--framesToPresence <= 0) {
            framesToPresence = PRESENCE_EVERY_FRAMES
            presence = native.richPresence()
        }
    }

    override fun whilePaused() {
        applyPending()
        native.idle()
    }

    override fun onConsoleReset() = native.reset()

    override fun onProgressRestored() {
        restored = true
    }

    /** Touches native only if [start] ran: a session that never started holds nothing. */
    override fun close() {
        if (!started.get() || !closed.compareAndSet(false, true)) return
        native.unloadGame()
        native.attachMemory(false)
        client.detach(this)
    }

    /**
     * The quick menu's view, or null when this game has no achievements this session. Reads the counts and the list,
     * which don't touch game memory (call on an IO thread); the rich presence line is the emulation thread's copy.
     */
    fun menu(): RaMenu? = when (gameState.value) {
        is RaGameState.Unavailable -> null
        RaGameState.Loading -> LOADING_MENU
        is RaGameState.Ready -> RaMenu(
            RaTexts.summary(native.summary()),
            presence,
            AchievementRows.parse(native.achievements())
        )
    }

    internal fun onEvent(event: RaEvent) {
        when (event) {
            is RaEvent.GameLoaded -> loaded(event)
            is RaEvent.GameFailed -> gameFailed(event)
            is RaEvent.LoginFailed -> loginFailed(event)
            else -> overlay.apply(event)
        }
    }

    internal fun onLoggedOut() = unavailable(RaTexts.LOGGED_OUT)

    /** RC_ABORTED belongs to a load that's no longer current (rcheevos replaced or cancelled it): not this game. */
    private fun gameFailed(event: RaEvent.GameFailed) {
        if (event.result != RaResult.ABORTED) unavailable(RaTexts.gameFailed(event.result, event.message))
    }

    private fun loginFailed(event: RaEvent.LoginFailed) {
        if (gameState.value == RaGameState.Loading) unavailable(RaTexts.loginFailedAtStart(event.result, event.message))
    }

    private fun loaded(event: RaEvent.GameLoaded) {
        gameState.value = RaGameState.Ready(event.gameId, event.title)
        overlay.show(event.title, RaTexts.loaded(event.achievements, event.unlocked))
    }

    private fun unavailable(reason: String) {
        if (gameState.value is RaGameState.Unavailable) return
        gameState.value = RaGameState.Unavailable(reason)
        overlay.show(reason)
    }

    /** A state load or rewind step since the last frame: achievements start over from the restored moment. */
    private fun applyPending() {
        if (restored) {
            restored = false
            native.reset()
        }
    }

    companion object {
        /** What the quick menu shows from the moment a session exists until the game's list is in. */
        val LOADING_MENU = RaMenu(RaTexts.LOADING, "", emptyList())

        /** About once a second at 60 fps. */
        private const val PRESENCE_EVERY_FRAMES = 60
    }
}
