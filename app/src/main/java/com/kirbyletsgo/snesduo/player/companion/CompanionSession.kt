package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.JsonTree
import com.kirbyletsgo.snesduo.companion.PackStyles
import com.kirbyletsgo.snesduo.companion.ScriptFailure
import com.kirbyletsgo.snesduo.companion.runtime.CompanionRuntime
import com.kirbyletsgo.snesduo.companion.runtime.PackScriptHost
import com.kirbyletsgo.snesduo.companion.runtime.RuntimeListener
import com.kirbyletsgo.snesduo.companion.runtime.SnapshotRelay
import com.kirbyletsgo.snesduo.packs.CompanionGame
import com.kirbyletsgo.snesduo.packs.PackChoiceRows
import com.kirbyletsgo.snesduo.packs.PackLibrary
import com.kirbyletsgo.snesduo.packs.PreparedPack
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener

/**
 * One game's companion: the screen model ([controller]), its windows on the other display ([CompanionWindows]), and
 * the pack's script ([runtime], driven by the emulation thread through `GameSession`). Main thread only, except the
 * runtime listener's calls (emulation thread), which hop to the main thread or a worker.
 *
 * The pack is prepared (file IO, off the main thread) the first time a window shows, so a one-display device never
 * loads a script. The runtime runs only while the companion is on screen: when its window goes (HOME, display
 * removed, the player closed it) the runtime is paused, never detached, so the script's state survives and resumes.
 * The emulation thread unloads the script when the game ends. The owner MUST call [close] from its onDestroy.
 */
@Suppress("LongParameterList") // the last two are test seams
class CompanionSession(
    private val activity: Activity,
    private val scope: CoroutineScope,
    private val library: PackLibrary,
    private val writes: CoroutineScope,
    private val input: CompanionInput,
    fps: () -> Double,
    host: PackScriptHost = NativePackScriptHost,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {
    private val main = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "companion-snapshot").apply { isDaemon = true }
    }
    val controller = CompanionController(PackStyles.builtIn(activity))
    private val relay = SnapshotRelay(worker) { values -> main.post { controller.update(values) } }
    val runtime = CompanionRuntime(host, Listener(), fps).apply { setOnScreen(false) }
    private var windows: CompanionWindows? = null
    private var game: CompanionGame? = null
    private var prepared = false

    /**
     * The pack copy this session shows (and its script reads), and whether the session closed. Guarded by
     * [copyLock]: a copy is adopted on the IO thread, so a prepare whose coroutine was cancelled still hands it over.
     */
    private val copyLock = Any()
    private var copy: File? = null
    private var closed = false

    /**
     * Opens the companion for [game] if there's another display (now or later); on one display nothing runs. While
     * the game isn't [started] (in the background) nothing opens until [onStart].
     */
    fun start(game: CompanionGame, started: Boolean = true) {
        if (this.game != null) return
        this.game = game
        controller.onUiChange = runtime::setUi
        controller.onCall = runtime::call
        controller.onRetry = runtime::retry
        windows = CompanionWindows(activity, controller, input, onAvailable = ::onAvailable).also { it.open(started) }
    }

    /** True while the companion has a window on screen. */
    val isShowing: Boolean get() = windows?.isShowing == true

    fun onStart() = windows?.onStart()

    fun onStop() = windows?.onStop()

    /** The player is going away. The emulation thread shuts the runtime down itself when the game unloads. */
    fun close() {
        synchronized(copyLock) { closed = true }
        windows?.close()
        windows = null
        // A loaded script still reads its copy until the emulation thread shuts it down (Listener.onShutdown);
        // otherwise nothing will load it any more (retired), so it goes now. This covers a prepare that was
        // cancelled, and a game that never ran a frame (ROM load failure, core-lock timeout).
        if (!runtime.retire()) releaseCopy()
        runtime.setOnScreen(false)
        worker.shutdown()
    }

    private fun onAvailable(available: Boolean) {
        Log.i(TAG, if (available) "Companion on screen: script runs" else "Companion off screen: script paused")
        runtime.setOnScreen(available)
        if (available && !prepared) prepare()
    }

    private fun prepare() {
        val game = game ?: return
        prepared = true
        controller.showMessage("Companion", "Loading…")
        scope.launch {
            val result = withContext(io) {
                runCatching { library.prepare(game) }
                    .onFailure { Log.w(TAG, "Couldn't prepare the companion pack", it) }
                    .getOrDefault(PreparedPack.None)
                    .also { if (it is PreparedPack.Ready) adopt(it.copy) }
            }
            if (synchronized(copyLock) { closed }) return@launch
            when (result) {
                PreparedPack.None -> controller.showMessage(
                    "No companion pack",
                    "In the library: ⋮ (or Y › Game settings) › Companion pack."
                )
                is PreparedPack.Problem -> controller.showProblem(result.packName, result.problem)
                is PreparedPack.Ready -> {
                    controller.showPack(result.pack)
                    if (result.byTitle) {
                        controller.showNotice("Picked automatically: ${PackChoiceRows.ANOTHER_VERSION}.")
                    }
                    result.runtime?.let {
                        runtime.setUi(controller.uiState)
                        runtime.attach(it)
                    }
                }
            }
        }
    }

    /** Takes [dir] as this session's copy, or releases it at once when the session already closed. IO thread. */
    private fun adopt(dir: File) {
        val keep = synchronized(copyLock) {
            if (!closed) copy = dir
            !closed
        }
        if (!keep) runCatching { library.release(dir) }
    }

    private fun releaseCopy() {
        val dir = synchronized(copyLock) { copy.also { copy = null } } ?: return
        writes.launch(io) { runCatching { library.release(dir) } }
    }

    private inner class Listener : RuntimeListener {
        override fun onSnapshot(json: String) = relay.offer(json)

        override fun onActionResult(json: String) {
            val result = runCatching { JsonTree.convertValue(JSONTokener(json).nextValue()) }.getOrNull() ?: return
            main.post { controller.applyScriptResult(result) }
        }

        override fun onFailure(failure: ScriptFailure?) {
            main.post { controller.showScriptFailure(failure) }
        }

        override fun onStoreChanged(packId: String, json: String) {
            val crc = game?.crc32 ?: return
            writes.launch(io) {
                runCatching { library.writeStore(packId, crc, json) }
                    .onFailure { Log.w(TAG, "Couldn't save the pack's store", it) }
            }
        }

        override fun onConsentNeeded(packId: String) = Unit // Plan 4d asks the player

        // Emulation thread: the release itself runs off it (it takes the install lock).
        override fun onShutdown() = releaseCopy()
    }

    private companion object {
        const val TAG = "CompanionSession"
    }
}
