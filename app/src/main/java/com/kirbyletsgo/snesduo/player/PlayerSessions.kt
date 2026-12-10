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
 * Which game is running. The core is process-wide, so only one game may run. The library [reserve]s the session
 * before it starts the player (so a second tap can't start a second player), the player adopts the reservation in
 * onCreate ([begin]), and its emulation thread ends it when the game is unloaded and saved ([end]). Thread-safe.
 */
class PlayerSessions(private val clock: () -> Long = System::currentTimeMillis) {
    private val state = MutableStateFlow<RunningGame?>(null)
    val running: StateFlow<RunningGame?> = state.asStateFlow()

    private var nextToken = 1L
    private var owner: Long? = null
    private var quit: (() -> Unit)? = null

    /** A player adopted the reservation; until then it expires after [RESERVATION_TIMEOUT_MS]. */
    private var begun = false
    private var reservedAt = 0L

    /** The player is gone (onDestroy) but its emulation thread hasn't ended yet. */
    private var closing = false

    /**
     * Claims the session for [game] before its player starts. Returns the token to hand to the player, or null if a
     * game is already running (or reserved). Pair a token the player will never get with [end].
     */
    @Synchronized
    fun reserve(game: RunningGame): Long? {
        expireStaleReservation()
        if (owner != null) return null
        val token = nextToken++
        owner = token
        quit = null
        begun = false
        closing = false
        reservedAt = clock()
        state.value = game
        return token
    }

    /**
     * The player for [token] has started; [quit] closes it (called from the main thread). False if [token] isn't the
     * live reservation (another game owns the session, it ended or expired, or it was already adopted): the player
     * must close without touching the core.
     */
    @Synchronized
    fun begin(token: Long, quit: () -> Unit): Boolean {
        if (owner != token || begun || closing) return false
        begun = true
        this.quit = quit
        return true
    }

    /**
     * Why [begin] refused [token]: true when another game holds the session, false when [token]'s own session is
     * over or closing (the player was recreated, or restored after the process died).
     */
    @Synchronized
    fun heldByAnother(token: Long): Boolean = owner.let { it != null && it != token }

    /** The session behind [token] is over (game unloaded, saves written). Ignored if a newer session began. */
    @Synchronized
    fun end(token: Long) {
        if (owner != token) return
        owner = null
        quit = null
        begun = false
        closing = false
        state.value = null
    }

    /**
     * The player behind [token] is being destroyed; its emulation thread is still unloading (or hung). From now on
     * there is no activity to bring forward or close, so [decide] answers Start (callers then wait in [awaitIdle]).
     * Ignored if a newer session began.
     */
    @Synchronized
    fun detach(token: Long) {
        if (owner != token) return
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
        expireStaleReservation()
        val current = state.value ?: return LaunchDecision.Start
        if (closing) return LaunchDecision.Start
        return if (current.crc32 == crc32) LaunchDecision.BringForward else LaunchDecision.Switch(current)
    }

    /** Suspends until no game is running; false if that took longer than [timeoutMs]. */
    suspend fun awaitIdle(timeoutMs: Long = 5_000): Boolean = withTimeoutOrNull(timeoutMs) {
        running.first { it == null }
        true
    } ?: false

    /** A reservation whose player never started (startActivity failed, the activity never came up) is dropped. */
    private fun expireStaleReservation() {
        val token = owner ?: return
        if (!begun && !closing && clock() - reservedAt > RESERVATION_TIMEOUT_MS) end(token)
    }

    private companion object {
        const val RESERVATION_TIMEOUT_MS = 10_000L
    }
}
