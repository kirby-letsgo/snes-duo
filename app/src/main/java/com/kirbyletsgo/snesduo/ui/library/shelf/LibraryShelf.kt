package com.kirbyletsgo.snesduo.ui.library.shelf

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.packs.PackChoiceRow
import com.kirbyletsgo.snesduo.secondscreen.SecondScreenWindows
import com.kirbyletsgo.snesduo.ui.library.LibraryItem
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** An activity of ours over which the shelf stays on the second screen (the library and the screens it opens). */
interface HostsShelf {
    /** True for the library, which forwards controller keys to the shelf's pack chooser ([LibraryShelf.onKey]). */
    val drivesChooser: Boolean get() = false
}

/**
 * An activity showing a running game or its companion (PlayerActivity, CompanionActivity). While one exists the shelf
 * stays closed, even when no session is running (a start that failed after the player opened), so the shelf and the
 * companion never share a screen.
 */
interface ShowsGame

/** A game's installed packs and its stored choice (game_settings.packId). */
data class PackSetup(val choices: PackChoices, val packId: String?)

/** Where the shelf's database and file work happens: [AppShelfData] in the app, a fake in tests. */
interface ShelfData {
    /** Battery save, newest state and pack status for [game]. Runs on the IO dispatcher. */
    suspend fun details(game: GameEntity): ShelfDetails

    suspend fun packSetup(game: GameEntity): PackSetup

    /** Stores [packId] as the game's pack (null = automatic). */
    suspend fun choose(crc32: Long, packId: String?)

    /** Deletes an installed pack; false if it couldn't be. */
    suspend fun delete(packId: String): Boolean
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
 * read off the main thread, and a result for a game that's no longer selected is dropped.
 *
 * The Companion pack button opens the pack chooser here ([openChooser]) while the library is the host; the library
 * hands it controller keys ([onKey]) because the window can't take focus. Main thread only.
 */
class LibraryShelf(
    private val data: ShelfData,
    private val scope: CoroutineScope,
    private val openPackScreen: (host: Activity, game: GameEntity, startImport: Boolean) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO
) : Application.ActivityLifecycleCallbacks {
    private class Hosting(val activity: Activity, val windows: SecondScreenWindows, val drivesChooser: Boolean)

    val ui = ShelfUi()
    internal val actions = ShelfActions(
        onPackStatus = ::onPackStatus,
        onChoiceTap = { index -> ui.chooser?.let { perform(ShelfChooser.tap(it, index)) } },
        onDeleteTap = { index -> ui.chooser?.let { perform(ShelfChooser.tapDelete(it, index)) } },
        onConfirmTap = { delete -> ui.chooser?.let { perform(ShelfChooser.tapConfirm(it, delete)) } }
    )

    /** Host activities started now, oldest first. */
    private val started = LinkedHashSet<Activity>()

    /** Previous hosts' windows, closing once the current host's window has drawn. */
    private val leaving = mutableListOf<Hosting>()

    /** Key codes pressed while the chooser was open: their releases are the chooser's too. */
    private val held = HashSet<Int>()
    private var current: Hosting? = null
    private var sessionRunning = false

    /** [ShowsGame] activities created and not yet destroyed. */
    private val gameScreens = HashSet<Activity>()
    private var starting = false
    private var detailsJob: Job? = null
    private var chooserJob: Job? = null

    /** Robolectric can't put a host on a secondary display; tests name a host's display here. */
    internal var ownerDisplayForTest: ((Activity) -> Int?)? = null

    /** Serialises pack-choice writes (a Mutex is fair, so they run in the order they were asked for). */
    private val choosing = Mutex()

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
        if (activity in gameScreens) closeForGame { gameScreens.remove(activity) }
        started.remove(activity)
        leaving.filter { it.activity === activity }.forEach(::finishLeaving)
        val host = current?.takeIf { it.activity === activity } ?: return
        leaveChooser()
        host.windows.close()
        current = null
        ui.onScreen = false
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (activity is ShowsGame) closeForGame { gameScreens += activity }
    }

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

    private val closedForGame: Boolean get() = sessionRunning || starting || gameScreens.isNotEmpty()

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
        if (item?.key != ui.selection?.key) {
            ui.details = null
            if (ui.chooser?.crc32 != (item as? LibraryItem.Game)?.game?.crc32) leaveChooser()
        }
        ui.selection = item
        refreshDetails()
    }

    /**
     * The Companion pack button: opens the chooser for [game] on the second screen, where the library's controller
     * drives it. False when that can't be (one display, a game running, or the library isn't the host): the caller
     * opens CompanionPackActivity instead.
     */
    fun openChooser(game: GameEntity): Boolean {
        val host = current ?: return false
        if (closedForGame || !host.drivesChooser || !host.windows.isShowing) return false
        select(LibraryItem.Game(game))
        ui.chooser = ChooserState(game.crc32, game.title)
        loadChoices(game)
        return true
    }

    /**
     * The library's key events, before its own handling: true when the chooser took the event. Moves act on press
     * (and repeat), buttons on release. Every gamepad key pressed while the chooser is open is swallowed through its
     * release, so the B that closes it never reaches the library as BACK.
     */
    fun onKey(event: KeyEvent): Boolean {
        val key = ShelfChooser.keyFor(event.keyCode)
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> onKeyDown(event, key)
            KeyEvent.ACTION_UP -> onKeyUp(event, key)
            else -> false
        }
    }

    /** Closes every shelf window (tests; the app never needs it otherwise). */
    fun close() = closeAll()

    /** Closes the pack chooser, if open (the library opened its Folders page). */
    fun closeChooser() = leaveChooser()

    private fun onKeyDown(event: KeyEvent, key: ShelfChooser.Key?): Boolean {
        val chooser = ui.chooser
        if (chooser == null) {
            held.remove(event.keyCode) // the chooser closed while this key was down: its release is the library's
            return false
        }
        if (key == null && !KeyEvent.isGamepadButton(event.keyCode)) return false
        held += event.keyCode
        if (key?.isMove == true) perform(ShelfChooser.onKey(chooser, key))
        return true
    }

    private fun onKeyUp(event: KeyEvent, key: ShelfChooser.Key?): Boolean {
        if (!held.remove(event.keyCode)) return false
        val button = key?.takeIf { !it.isMove } ?: return true
        val chooser = ui.chooser ?: return true
        if (!event.isCanceled) perform(ShelfChooser.onKey(chooser, button))
        return true
    }

    private fun hostOn(activity: Activity) {
        val old = current
        if (old?.activity === activity) { // back from the background: the same window again
            old.windows.onStart()
            if (!old.windows.isOpen) old.windows.open(started = true)
            ui.onScreen = old.windows.isShowing
            refreshDetails()
            return
        }
        leaveChooser() // the chooser is driven by the library's keys; another host can't drive it
        held.clear() // keys held on the previous host are released there
        val windows = SecondScreenWindows(
            activity,
            SecondScreenWindows.Labels(TAG, owner = activity.javaClass.simpleName, window = "shelf"),
            newPresentation = { display -> ShelfPresentation(activity, display, ui, actions) },
            onAvailable = { available -> if (current?.activity === activity) onAvailable(available) }
        )
        val next = Hosting(activity, windows, (activity as? HostsShelf)?.drivesChooser == true)
        current = next
        ownerDisplayForTest?.invoke(activity)?.let { windows.ownerDisplayForTest = it }
        windows.open(started = true)
        // Not the previous host's value: this host may get no window (it's on the other display, or refused).
        ui.onScreen = windows.isShowing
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
        leaveChooser()
        current?.windows?.onStop()
        ui.onScreen = false
    }

    private fun closeAll() {
        leaveChooser()
        detailsJob?.cancel()
        leaving.toList().forEach(::finishLeaving)
        current?.windows?.close()
        current = null
        ui.onScreen = false
    }

    private fun onAvailable(available: Boolean) {
        ui.onScreen = available
        if (available) {
            refreshDetails()
        } else {
            detailsJob?.cancel()
            leaveChooser() // no window to drive: the controller goes back to the library
        }
    }

    /** A tap on the pack line: the chooser over the library, the pack screen over our other screens. */
    private fun onPackStatus() {
        val host = current ?: return
        val game = selectedGame() ?: return
        if (!openChooser(game)) openPackScreen(host.activity, game, false)
    }

    private fun perform(result: ShelfChooser.Result) {
        val before = ui.chooser ?: return
        ui.chooser = result.state
        when (val command = result.command) {
            null -> Unit
            ShelfChooser.Command.Back -> leaveChooser()
            ShelfChooser.Command.Import -> startImport(before.crc32)
            is ShelfChooser.Command.Apply -> choose(before.crc32, command.packId)
            is ShelfChooser.Command.Delete -> delete(before.crc32, command.row)
        }
    }

    private fun startImport(crc32: Long) {
        val host = current ?: return
        val game = selectedGame()?.takeIf { it.crc32 == crc32 } ?: return
        leaveChooser()
        openPackScreen(host.activity, game, true)
    }

    /** Stores the choice; [choosing] keeps quick repeated A presses landing in the order they were made. */
    private fun choose(crc32: Long, packId: String?) {
        scope.launch {
            val stored = choosing.withLock {
                withContext(io) { attempt("store the pack choice") { data.choose(crc32, packId) } } != null
            }
            if (!stored) {
                note(crc32, "Couldn't save the choice")
                // The radio moved when A was pressed: put it back on what's really stored.
                selectedGame()?.takeIf { it.crc32 == crc32 }?.let(::loadChoices)
            }
            refreshDetails()
        }
    }

    private fun delete(crc32: Long, row: PackChoiceRow) {
        val id = row.value ?: return
        scope.launch {
            val deleted = withContext(io) { attempt("delete pack $id") { data.delete(id) } } == true
            note(crc32, if (deleted) "Deleted ${row.label}" else "Couldn't delete ${row.label}")
            selectedGame()?.takeIf { it.crc32 == crc32 }?.let(::loadChoices)
            refreshDetails()
        }
    }

    private fun note(crc32: Long, text: String) {
        ui.chooser?.takeIf { it.crc32 == crc32 }?.let { ui.chooser = it.copy(message = text) }
    }

    private fun loadChoices(game: GameEntity) {
        chooserJob?.cancel()
        chooserJob = scope.launch {
            val setup = withContext(io) { attempt("read the installed packs") { data.packSetup(game) } }
            val now = ui.chooser?.takeIf { it.crc32 == game.crc32 } ?: return@launch
            ui.chooser = if (setup == null) {
                now.copy(message = "Couldn't read the installed packs")
            } else {
                ShelfChooser.loaded(now, setup.choices, setup.packId)
            }
        }
    }

    private fun leaveChooser() {
        chooserJob?.cancel()
        chooserJob = null
        ui.chooser = null
    }

    private fun selectedGame(): GameEntity? = (ui.selection as? LibraryItem.Game)?.game

    /** Reads the selected game's details, unless nothing can show them (no second screen: no IO at all). */
    private fun refreshDetails() {
        detailsJob?.cancel()
        val game = selectedGame() ?: return
        if (current?.windows?.isShowing != true) return // onAvailable(true) reads them once there is a window
        detailsJob = scope.launch {
            val details = withContext(io) { attempt("read details of ${game.title}") { data.details(game) } }
            // The selection may have moved on while this was read. Its cancel normally stops a stale read here
            // already; this check is the second line.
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
