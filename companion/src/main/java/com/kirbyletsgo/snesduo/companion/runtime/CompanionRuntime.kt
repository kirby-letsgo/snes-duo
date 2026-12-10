package com.kirbyletsgo.snesduo.companion.runtime

import com.kirbyletsgo.snesduo.companion.ScriptFailure
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * The companion pack's script on the emulation thread. [afterFrame] after each emulated frame (ticks `update()` every
 * `round(fps / tickHz)` frames), [whilePaused] while the game is paused (only work the UI asked for), [shutdown] when
 * the game ends. UI-side calls ([attach], [setUi], [call], [retry], [writeAccessChanged]) are thread-safe and take
 * effect between frames; a UI change or tap also ticks right away so the screen reacts quickly.
 *
 * Three failed `update()`s in a row (or a failed load) pause the script until [retry]; a later good update clears
 * the failure card. Store changes are handed to the listener at most every [STORE_INTERVAL_MS] and when the pack
 * goes away.
 *
 * An action the pack's manifest doesn't list in `writes` ([RuntimePack.writeActions]) has its writes refused with
 * [NOT_A_WRITE_ACTION], without asking or saving anything. Before each other action the runtime asks
 * [writeDecision]. On [WriteDecision.Ask] actions wait (the listener hears [RuntimeListener.onConsentNeeded] once per
 * wait) until [writeAccessChanged] or [refuseWaiting]. Before the first action that may write after a pack loads,
 * [beforeFirstWrite] runs (the app saves a safety state there); if it fails, that action's writes are refused with
 * [SAFETY_SAVE_FAILED] and the next one tries again.
 */
class CompanionRuntime(
    private val host: PackScriptHost,
    private val listener: RuntimeListener,
    private val fps: () -> Double,
    private val clock: () -> Long = { System.nanoTime() / NANOS_PER_MILLI }
) {
    @Volatile private var wanted: RuntimePack? = null
    private var loaded: RuntimePack? = null
    private var loadOk = false
    private var paused = false
    private var showingFailure = false
    private var streak = 0
    private var framesSinceTick = 0
    private var framesPerTick = 1
    private var lastStoreCheck = 0L
    private var consentAsked = false
    private var safetySaved = false
    private var lastUi: Map<String, Any?> = emptyMap()

    private val calls = ConcurrentLinkedQueue<Pair<String, List<Any?>>>()
    private val pendingUi = AtomicReference<Map<String, Any?>?>(null)

    // Set by UI threads, consumed with getAndSet on the emulation thread so a request made meanwhile isn't lost.
    private val tickRequested = AtomicBoolean(false)
    private val retryRequested = AtomicBoolean(false)
    private val accessChanged = AtomicBoolean(false)
    private val refusal = AtomicReference<Refusal?>(null)

    /** Questions asked so far ([RuntimeListener.onConsentNeeded]); a refusal answers the one current when made. */
    @Volatile private var questions = 0

    /** "Not now" for question number [question]. */
    private class Refusal(val reason: String, val question: Int)

    /** Asked before each action; replace it from any thread (4d supplies the real decision). */
    @Volatile var writeDecision: () -> WriteDecision = { WriteDecision.Denied(DEFAULT_DENY) }

    /**
     * Runs on the emulation thread, between frames, right before the first action allowed to write since the pack
     * loaded; true when it worked (the app saves a safety state). Set it before the game starts.
     */
    @Volatile var beforeFirstWrite: () -> Boolean = { true }

    @Volatile private var onScreen = true

    private val loadLock = Any()
    private var retired = false // guarded by loadLock
    private var hostLoaded = false // guarded by loadLock

    /**
     * Whether the companion can be seen. Off screen (no window, HOME, its window stopped) nothing runs: no load, no
     * ticks, no actions; the loaded script and its state stay as they are, and taps queued meanwhile wait. Back on
     * screen it ticks right away. Any thread.
     */
    fun setOnScreen(visible: Boolean) {
        onScreen = visible
        if (visible) tickRequested.set(true)
    }

    /** Runs [pack] from the next frame on (null: none). Any thread. */
    fun attach(pack: RuntimePack?) {
        wanted = pack
        tickRequested.set(true)
    }

    /** The screen's UI state (`ui` in Lua) changed. Any thread. */
    fun setUi(ui: Map<String, Any?>) {
        pendingUi.set(ui)
        tickRequested.set(true)
    }

    /** Queues `actions[name](args)`. Any thread. */
    fun call(name: String, args: List<Any?>) {
        if (calls.size < MAX_QUEUED_CALLS) calls.add(name to args)
        tickRequested.set(true)
    }

    /** The player tapped Retry on a paused script. Any thread. */
    fun retry() {
        retryRequested.set(true)
        tickRequested.set(true)
    }

    /** The write decision may have changed (an answer, the setting): held actions are looked at again. Any thread. */
    fun writeAccessChanged() {
        accessChanged.set(true)
        tickRequested.set(true)
    }

    /**
     * The player didn't answer (dismissed the question): the actions waiting now run with their writes refused with
     * [reason], and the next action asks again. Applies only to the question last asked, while its actions still
     * wait for it: once the decision is no longer [WriteDecision.Ask], or a newer question was asked, it does
     * nothing. Any thread.
     */
    fun refuseWaiting(reason: String) {
        refusal.set(Refusal(reason, questions))
        tickRequested.set(true)
    }

    fun afterFrame(frame: Long) {
        framesSinceTick++
        service(frame, timed = true)
    }

    fun whilePaused(frame: Long) = service(frame, timed = false)

    /**
     * The game switched the companion off after it threw: show [message] on a switched-off card (no Retry: nothing
     * drives the runtime any more). Called on the emulation thread.
     */
    fun reportStopped(message: String) {
        showingFailure = true
        listener.onFailure(ScriptFailure(message, paused = true, switchedOff = true))
    }

    fun shutdown() {
        wanted = null
        unloadCurrent()
        listener.onShutdown()
    }

    /**
     * The game is going away (its screen closed): no script loads from now on. True when one is loaded, so its pack
     * files are still read until the emulation thread shuts it down ([RuntimeListener.onShutdown] follows); false
     * when nothing is loaded and nothing will be. Any thread.
     */
    fun retire(): Boolean = synchronized(loadLock) {
        retired = true
        hostLoaded
    }

    /**
     * The game switched the runtime off without [shutdown] (its native library is missing, so the host can't be
     * called): nothing is loaded any more as far as the app is concerned. Reports [RuntimeListener.onShutdown].
     * Emulation thread.
     */
    fun abandon() {
        synchronized(loadLock) {
            retired = true
            hostLoaded = false
        }
        listener.onShutdown()
    }

    private fun service(frame: Long, timed: Boolean) {
        if (!onScreen) {
            saveStore(force = false)
            return
        }
        syncPack()
        val pack = loaded
        if (pack == null) {
            calls.clear()
            return
        }
        if (retryRequested.getAndSet(false)) retry(pack)
        if (paused) {
            calls.clear()
            refusal.set(null)
            return
        }
        if (accessChanged.getAndSet(false)) consentAsked = false
        val requested = tickRequested.getAndSet(false)
        pendingUi.getAndSet(null)?.let { ui ->
            lastUi = ui
            host.setUi(ui)?.let { report("ui: $it", paused = false) }
        }
        val dismissed = refusal.getAndSet(null)?.takeIf { consentAsked && it.question == questions }?.reason
        runCalls(pack, dismissed)
        if (requested || (timed && framesSinceTick >= framesPerTick)) {
            framesSinceTick = 0
            tick(frame)
        }
        saveStore(force = false)
    }

    private fun syncPack() {
        val want = wanted
        if (want === loaded) return
        unloadCurrent()
        if (want == null || !claimLoad()) return
        loaded = want
        load(want)
    }

    /** Marks a script as loaded unless [retire]d; checked and set together so [retire]'s answer holds. */
    private fun claimLoad(): Boolean = synchronized(loadLock) {
        if (retired) return false
        hostLoaded = true
        true
    }

    private fun load(pack: RuntimePack) {
        framesPerTick = (fps() / pack.tickHz).roundToInt().coerceAtLeast(1)
        val error = host.load(pack.source, pack.dir, pack.cartMap, pack.store)
        if (error != null) {
            loadOk = false
            paused = true
            report(error, paused = true)
            return
        }
        loadOk = true
        if (lastUi.isNotEmpty()) host.setUi(lastUi)
        tickRequested.set(true)
        lastStoreCheck = clock()
    }

    private fun unloadCurrent() {
        if (loaded == null) return
        if (loadOk) saveStore(force = true)
        host.unload()
        synchronized(loadLock) { hostLoaded = false }
        loaded = null
        loadOk = false
        paused = false
        streak = 0
        consentAsked = false
        safetySaved = false
        framesSinceTick = 0
        calls.clear()
        refusal.set(null)
        if (showingFailure) {
            showingFailure = false
            listener.onFailure(null)
        }
    }

    private fun retry(pack: RuntimePack) {
        if (!paused) return
        paused = false
        streak = 0
        if (showingFailure) {
            showingFailure = false
            listener.onFailure(null)
        }
        if (loadOk) {
            tickRequested.set(true)
        } else {
            host.unload() // whatever the failed load left behind
            load(pack)
        }
    }

    /** Runs the queued actions; [refusal]: the player dismissed the question, so waiting actions are refused. */
    private fun runCalls(pack: RuntimePack, refusal: String?) {
        var refused = false
        while (true) {
            val (name, args) = calls.peek() ?: break
            val listed = pack.writeActions?.contains(name) != false
            var decision = if (listed) writeDecision() else WriteDecision.Denied(NOT_A_WRITE_ACTION)
            if (decision == WriteDecision.Ask && refusal != null) {
                decision = WriteDecision.Denied(refusal)
                refused = true
            }
            if (decision == WriteDecision.Ask) {
                if (!consentAsked) {
                    consentAsked = true
                    questions++
                    listener.onConsentNeeded(pack.id)
                }
                return
            }
            calls.poll()
            val deny = denyReason(decision)
            when (val result = host.action(name, args, deny)) {
                is ScriptResult.Ok -> result.json?.let(listener::onActionResult)
                is ScriptResult.Failed -> report("actions.$name: ${result.message}", paused = false)
            }
        }
        if (refused) consentAsked = false // the next action asks again
    }

    /** Null when the action may write: the first such action since the pack loaded makes the safety save first. */
    private fun denyReason(decision: WriteDecision): String? {
        if (decision is WriteDecision.Denied) return decision.reason
        if (!safetySaved) safetySaved = beforeFirstWrite()
        return if (safetySaved) null else SAFETY_SAVE_FAILED
    }

    private fun tick(frame: Long) {
        when (val result = host.update(frame)) {
            is ScriptResult.Ok -> {
                streak = 0
                if (showingFailure) {
                    showingFailure = false
                    listener.onFailure(null)
                }
                result.json?.let(listener::onSnapshot)
            }
            is ScriptResult.Failed -> {
                streak++
                paused = streak >= MAX_FAILURES
                report(result.message, paused)
            }
        }
    }

    private fun report(message: String, paused: Boolean) {
        showingFailure = true
        listener.onFailure(ScriptFailure(message, paused))
    }

    private fun saveStore(force: Boolean) {
        val pack = loaded ?: return
        if (!loadOk) return
        val now = clock()
        if (!force && now - lastStoreCheck < STORE_INTERVAL_MS) return
        lastStoreCheck = now
        host.takeStore()?.let { listener.onStoreChanged(pack.id, it) }
    }

    companion object {
        const val MAX_FAILURES = 3
        const val MAX_QUEUED_CALLS = 32
        const val STORE_INTERVAL_MS = 2_000L
        const val DEFAULT_DENY = "This pack can't change games"
        const val NOT_A_WRITE_ACTION = "This action isn't listed in the pack's \"writes\", so it can't change games"
        const val SAFETY_SAVE_FAILED = "Couldn't make a safety save state first, so nothing was changed"
        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
