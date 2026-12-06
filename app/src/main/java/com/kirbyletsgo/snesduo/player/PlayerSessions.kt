package com.kirbyletsgo.snesduo.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The game a player is running (or still closing). */
data class RunningGame(val crc32: Long, val title: String)

/** What tapping a game in the library should do. */
sealed interface LaunchDecision {
    data object Start : LaunchDecision

    data object BringForward : LaunchDecision

    data class Switch(val current: RunningGame) : LaunchDecision
}

/**
 * Which game is running. The core is process-wide, so only one game may run: a player registers in onCreate
 * ([begin]) and its emulation thread unregisters when the game is unloaded and saved ([end]). Thread-safe.
 */
class PlayerSessions {
    private val state = MutableStateFlow<RunningGame?>(null)
    val running: StateFlow<RunningGame?> = state.asStateFlow()

    private var owner: Any? = null
    private var quit: (() -> Unit)? = null

    /** The player is gone (onDestroy) but its emulation thread hasn't ended yet. */
    private var closing = false

    /** Registers [game]; [quit] closes its player (called from the main thread). Returns the token for [end]. */
    @Synchronized
    fun begin(game: RunningGame, quit: () -> Unit): Any {
        val token = Any()
        owner = token
        this.quit = quit
        closing = false
        state.value = game
        return token
    }

    /** The session behind [token] is over (game unloaded, saves written). Ignored if a newer session began. */
    @Synchronized
    fun end(token: Any) {
        if (owner !== token) return
        owner = null
        quit = null
        closing = false
        state.value = null
    }

    /**
     * The player behind [token] is being destroyed; its emulation thread is still unloading (or hung). From now on
     * there is no activity to bring forward or close, so [decide] answers Start (callers then wait in [awaitIdle]).
     * Ignored if a newer session began.
     */
    @Synchronized
    fun detach(token: Any) {
        if (owner !== token) return
        quit = null
        closing = true
    }

    /** Asks the running player to close. Main thread. */
    fun requestQuit() {
        val close = synchronized(this) { quit }
        close?.invoke()
    }

    @Synchronized
    fun decide(crc32: Long): LaunchDecision {
        val current = state.value ?: return LaunchDecision.Start
        if (closing) return LaunchDecision.Start
        return if (current.crc32 == crc32) LaunchDecision.BringForward else LaunchDecision.Switch(current)
    }

    /** Suspends until no game is running; false if that took longer than [timeoutMs]. */
    suspend fun awaitIdle(timeoutMs: Long = 5_000): Boolean = withTimeoutOrNull(timeoutMs) {
        running.first { it == null }
        true
    } ?: false
}
