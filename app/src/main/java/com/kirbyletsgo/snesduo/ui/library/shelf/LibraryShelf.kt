package com.kirbyletsgo.snesduo.ui.library.shelf

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.secondscreen.SecondScreenWindows
import com.kirbyletsgo.snesduo.ui.library.LibraryItem
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An activity of ours over which the shelf stays on the second screen (the library and the screens it opens). */
interface HostsShelf {
    /** True for the library, which forwards controller keys to the shelf's pack chooser ([LibraryShelf.onKey]). */
    val drivesChooser: Boolean get() = false
}

/** Where the shelf's database and file reads come from: [AppShelfData] in the app, a fake in tests. */
interface ShelfData {
    /** Battery save, newest state and pack status for [game]. Runs on the IO dispatcher. */
    suspend fun details(game: GameEntity): ShelfDetails
}

/**
 * The second screen while our non-player screens are up: the library's selected game and a clock ([ShelfScreen]).
 * App-scoped (one in AppGraph, registered for activity callbacks by SnesDuoApp); Presentations only, so a host on a
 * secondary display gets no shelf.
 *
 * A Presentation belongs to one activity's window, so each started [HostsShelf] activity gets its own
 * [SecondScreenWindows]. A host that starts (Android starts it before the previous one stops) opens its window first;
 * the previous host's window closes once the new one's first frame is on screen (at most [HANDOFF_TIMEOUT_MS]), so the
 * second screen never shows the launcher between our screens. Every window draws the same [ui]. With no host started
 * (the app in the background) the window hides; a running or starting game closes it ([setGameRunning]) so it never
 * shares a display with the game's companion. A host's window closes in its onDestroy at the latest. Details are
 * read off the main thread, and a result for a game that's no longer selected is dropped. Main thread only.
 */
class LibraryShelf(
    private val data: ShelfData,
    private val scope: CoroutineScope,
    private val openPackScreen: (host: Activity, game: GameEntity, startImport: Boolean) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO
) : Application.ActivityLifecycleCallbacks {
    private class Hosting(val activity: Activity, val windows: SecondScreenWindows, val drivesChooser: Boolean)

    val ui = ShelfUi()
    internal val actions = ShelfActions(onPackStatus = ::onPackStatus)

    /** Host activities started now, oldest first. */
    private val started = LinkedHashSet<Activity>()

    /** Previous hosts' windows, closing once the current host's window has drawn. */
    private val leaving = mutableListOf<Hosting>()
    private var current: Hosting? = null
    private var sessionRunning = false
    private var starting = false
    private var detailsJob: Job? = null

    override fun onActivityStarted(activity: Activity) {
        if (activity !is HostsShelf) return
        started.remove(activity)
        started += activity
        if (!closedForGame) hostOn(activity)
    }

    override fun onActivityStopped(activity: Activity) {
        if (!started.remove(activity) || current?.activity !== activity) return
        val next = started.lastOrNull()
        if (next != null && !closedForGame) hostOn(next) else toBackground()
    }

    override fun onActivityDestroyed(activity: Activity) {
        started.remove(activity)
        leaving.filter { it.activity === activity }.forEach(::finishLeaving)
        val host = current?.takeIf { it.activity === activity } ?: return
        host.windows.close()
        current = null
        ui.onScreen = false
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    /**
     * Mirrors PlayerSessions.running (and is set by the library around its startActivity): while a game session is
     * running or reserved, every shelf window is closed, so it never shares a display with the game's companion.
     */
    fun setGameRunning(running: Boolean) = closeForGame { sessionRunning = running }

    /**
     * True while the library prepares a game (waiting for the previous one to save, staging the ROM): closed, so a
     * game switch doesn't bring the shelf back between the old session's end and the new one's start.
     */
    fun setGameStarting(starting: Boolean) = closeForGame { this.starting = starting }

    /**
     * Runs [prepare] (waiting for the previous game, staging the ROM, starting the player) with the shelf closed as
     * "starting", and clears that afterwards even when [prepare] fails or its coroutine is cancelled (the library
     * destroyed mid-stage). A player started inside [prepare] has already set [setGameRunning], so the shelf then
     * stays closed for its session.
     */
    suspend fun whileGameStarts(prepare: suspend () -> Unit) {
        setGameStarting(true)
        try {
            prepare()
        } finally {
            setGameStarting(false)
        }
    }

    private val closedForGame: Boolean get() = sessionRunning || starting

    /** Applies [change]; closing for a game closes every window at once, reopening shows the latest started host. */
    private fun closeForGame(change: () -> Unit) {
        val wasClosed = closedForGame
        change()
        if (closedForGame == wasClosed) return
        if (closedForGame) closeAll() else started.lastOrNull()?.let(::hostOn)
    }

    /** The library's selection (the focused or tapped cartridge), or null when it shows no games. */
    fun select(item: LibraryItem?) {
        if (item == ui.selection) return
        if (item?.key != ui.selection?.key) ui.details = null
        ui.selection = item
        refreshDetails()
    }

    /** Closes every shelf window (tests; the app never needs it otherwise). */
    fun close() = closeAll()

    private fun hostOn(activity: Activity) {
        val old = current
        if (old?.activity === activity) { // back from the background: the same window again
            old.windows.onStart()
            if (!old.windows.isOpen) old.windows.open(started = true)
            ui.onScreen = old.windows.isShowing
            refreshDetails()
            return
        }
        val windows = SecondScreenWindows(
            activity,
            SecondScreenWindows.Labels(TAG, owner = activity.javaClass.simpleName, window = "shelf"),
            newPresentation = { display -> ShelfPresentation(activity, display, ui, actions) },
            onAvailable = { available -> if (current?.activity === activity) onAvailable(available) }
        )
        val next = Hosting(activity, windows, (activity as? HostsShelf)?.drivesChooser == true)
        current = next
        windows.open(started = true)
        if (old != null) {
            leaving += old
            windows.afterFirstFrame(HANDOFF_TIMEOUT_MS) { finishLeaving(old) }
        }
        refreshDetails() // also picks up a pack chosen or a game saved on the screen we came from
    }

    private fun finishLeaving(hosting: Hosting) {
        if (leaving.remove(hosting)) hosting.windows.close()
    }

    private fun toBackground() {
        current?.windows?.onStop()
        ui.onScreen = false
    }

    private fun closeAll() {
        detailsJob?.cancel()
        leaving.toList().forEach(::finishLeaving)
        current?.windows?.close()
        current = null
        ui.onScreen = false
    }

    private fun onAvailable(available: Boolean) {
        ui.onScreen = available
        if (available) refreshDetails() else detailsJob?.cancel()
    }

    private fun onPackStatus() {
        val host = current ?: return
        val game = selectedGame() ?: return
        openPackScreen(host.activity, game, false)
    }

    private fun selectedGame(): GameEntity? = (ui.selection as? LibraryItem.Game)?.game

    /** Reads the selected game's details, unless nothing can show them (no second screen: no IO at all). */
    private fun refreshDetails() {
        detailsJob?.cancel()
        val game = selectedGame() ?: return
        if (current?.windows?.isShowing != true) return // onAvailable(true) reads them once there is a window
        detailsJob = scope.launch {
            val details = withContext(io) { attempt("read details of ${game.title}") { data.details(game) } }
            // The selection may have moved on while this was read.
            if (details != null && selectedGame()?.crc32 == game.crc32) ui.details = details
        }
    }

    /** [block]'s result, or null (logged) when it failed; a cancellation still cancels. */
    private suspend fun <T> attempt(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (
        @Suppress("TooGenericExceptionCaught") e: Exception
    ) {
        Log.w(TAG, "Couldn't $what", e)
        null
    }

    companion object {
        /** The longest a previous host's window stays once the new one is up, if no frame commit is reported. */
        internal const val HANDOFF_TIMEOUT_MS = 1500L
        private const val TAG = "LibraryShelf"
    }
}
