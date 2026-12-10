package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Composable
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.JsonTree
import com.kirbyletsgo.snesduo.companion.PackStyles
import com.kirbyletsgo.snesduo.companion.ScriptFailure
import com.kirbyletsgo.snesduo.companion.runtime.CompanionRuntime
import com.kirbyletsgo.snesduo.companion.runtime.PackScriptHost
import com.kirbyletsgo.snesduo.companion.runtime.RuntimeListener
import com.kirbyletsgo.snesduo.companion.runtime.SnapshotRelay
import com.kirbyletsgo.snesduo.companion.runtime.WriteDecision
import com.kirbyletsgo.snesduo.companion.runtime.WritePolicy
import com.kirbyletsgo.snesduo.packs.CompanionGame
import com.kirbyletsgo.snesduo.packs.PackChoiceRows
import com.kirbyletsgo.snesduo.packs.PackLibrary
import com.kirbyletsgo.snesduo.packs.PreparedPack
import com.kirbyletsgo.snesduo.settings.ConsentStore
import com.kirbyletsgo.snesduo.ui.library.shelf.ShelfTexts
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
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
 *
 * Pack writes ([consent]; without it every write is refused): the running copy's permission, the setting, the
 * player's answer for the copy's fingerprint decide each action ([PackWriteAccess]). An action that
 * needs the player's answer waits while [ConsentSources.ask] shows the question.
 */
@Suppress("LongParameterList") // the last two are test seams
class CompanionSession(
    private val activity: Activity,
    private val scope: CoroutineScope,
    private val library: PackLibrary,
    private val writes: CoroutineScope,
    private val input: CompanionInput,
    fps: () -> Double,
    private val consent: ConsentSources? = null,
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

    /** What the runtime asks before each action (emulation thread); [decisionKnown] once the flows answered. */
    @Volatile private var decision: WriteDecision = WriteDecision.Denied(CompanionRuntime.DEFAULT_DENY)

    @Volatile private var decisionKnown = false
    private var writer: Writer? = null
    private var policyJob: Job? = null

    /** The running pack as the consent question names it. */
    private class Writer(val name: String, val target: WriteTarget, val warning: String?, val access: PackWriteAccess)

    /**
     * The pack copy this session shows (and its script reads), and whether the session closed. Guarded by
     * [copyLock]: a copy is adopted on the IO thread, so a prepare whose coroutine was cancelled still hands it over.
     */
    private val copyLock = Any()
    private var copy: File? = null

    /** The periodic and shutdown saves of the pack's store run on IO threads: one at a time, the newest last. */
    private val stores = StoreWriter(library::writeStore)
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
        runtime.writeDecision = ::currentDecision
        windows = CompanionWindows(activity, controller, input, onAvailable = ::onAvailable).also { it.open(started) }
    }

    /** What the companion screen shows when the game has no pack; set before [start]. Null: a short card. */
    var noPackScreen: (@Composable () -> Unit)? = null

    /** True while the companion has a window on screen. */
    val isShowing: Boolean get() = windows?.isShowing == true

    fun onStart() = windows?.onStart()

    fun onStop() = windows?.onStop()

    /** The player is going away. The emulation thread shuts the runtime down itself when the game unloads. */
    fun close() {
        policyJob?.cancel()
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
                PreparedPack.None -> {
                    val screen = noPackScreen
                    if (screen != null) {
                        controller.showHost(screen)
                    } else {
                        controller.showMessage("No companion pack", ShelfTexts.NO_PACK_HINT)
                    }
                }
                is PreparedPack.Problem -> controller.showProblem(result.packName, result.problem)
                is PreparedPack.Ready -> {
                    controller.showPack(result.pack)
                    if (result.byTitle) {
                        controller.showNotice("Picked automatically: ${PackChoiceRows.ANOTHER_VERSION}.")
                    }
                    result.runtime?.let {
                        watchWrites(result, game)
                        runtime.setUi(controller.uiState)
                        runtime.attach(it)
                    }
                }
            }
        }
    }

    /**
     * Keeps [decision] up to date for [ready]'s copy on [game]: its own manifest says whether it may write, and its
     * fingerprint keys the player's answer. Until the first decision arrives actions wait without asking.
     */
    private fun watchWrites(ready: PreparedPack.Ready, game: CompanionGame) {
        val sources = consent ?: return
        val manifest = ready.pack.manifest
        val target = WriteTarget(game.crc32, manifest.id, ready.fingerprint, manifest.canWriteMemory)
        val access = PackWriteAccess(target, sources.settingOn, sources.store)
        val warning = ConsentText.warning(manifest.match(game.crc32, game.headerTitle), ready.byTitle)
        writer = Writer(manifest.name, target, warning, access)
        decisionKnown = false
        decision = if (target.canWrite) WriteDecision.Ask else WriteDecision.Denied(WritePolicy.NO_PERMISSION)
        policyJob?.cancel()
        policyJob = scope.launch {
            access.decisions.collect {
                decision = it
                decisionKnown = true
                runtime.writeAccessChanged() // held actions are looked at again (and asked about, if still Ask)
            }
        }
    }

    /** What the runtime asks before each action (emulation thread): the latest decision from [PackWriteAccess]. */
    private fun currentDecision(): WriteDecision = decision

    /** The runtime holds actions for an answer about [packId]: ask the player once. Main thread. */
    private fun askPlayer(packId: String) {
        val sources = consent ?: return
        val pack = writer?.takeIf { it.target.packId == packId } ?: return
        // Not known yet: the first decision calls writeAccessChanged, and the runtime asks again if it's still Ask.
        if (!decisionKnown || decision != WriteDecision.Ask || synchronized(copyLock) { closed }) return
        var answered = false
        val request = ConsentRequest(
            packName = pack.name,
            gameTitle = game?.title.orEmpty(),
            warning = pack.warning,
            remembered = pack.target.fingerprint != null
        ) { answer ->
            if (!answered) {
                answered = true
                Log.i(TAG, "Consent for ${pack.target.packId}: $answer")
                when (answer) {
                    ConsentAnswer.NOT_NOW -> runtime.refuseWaiting(WritePolicy.NOT_ANSWERED)
                    ConsentAnswer.ALLOW, ConsentAnswer.DENY ->
                        writes.launch(io) { pack.access.answer(answer == ConsentAnswer.ALLOW) }
                }
            }
        }
        sources.ask(request)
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
            stores.offer(packId, crc, json)
            writes.launch(io) {
                runCatching { stores.drain() }
                    .onFailure { Log.w(TAG, "Couldn't save the pack's store", it) }
            }
        }

        override fun onConsentNeeded(packId: String) {
            main.post { askPlayer(packId) }
        }

        // Emulation thread: the release itself runs off it (it takes the install lock).
        override fun onShutdown() = releaseCopy()
    }

    private companion object {
        const val TAG = "CompanionSession"
    }
}

/** What decides a pack's writes, and how to ask the player. */
class ConsentSources(
    /** Settings › Packs can change games. */
    val settingOn: Flow<Boolean>,
    val store: ConsentStore,
    /**
     * Shows [ConsentRequest] (main thread) and calls its answer once; one that can't be shown is answered
     * [ConsentAnswer.NOT_NOW]. While a question is showing, another may be dropped: the one on screen answers for
     * the same waiting actions.
     */
    val ask: (ConsentRequest) -> Unit
)
