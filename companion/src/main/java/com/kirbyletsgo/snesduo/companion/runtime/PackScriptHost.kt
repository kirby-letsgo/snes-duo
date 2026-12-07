package com.kirbyletsgo.snesduo.companion.runtime

import com.kirbyletsgo.snesduo.companion.ScriptFailure
import java.io.File

/** How the cartridge's RAM appears on the bus. Codes match the engine's `sd_cart_map` (NativeScript.CART_*). */
enum class CartMap(val code: Int) { NONE(0), LOROM(1), HIROM(2), SA1(3), SUPERFX(4) }

/** One call's outcome: the returned table as JSON (null: no table), or why it failed. */
sealed interface ScriptResult {
    data class Ok(val json: String?) : ScriptResult

    data class Failed(val message: String) : ScriptResult
}

/** The pack's Lua VM as the runtime sees it (NativeScript in the app, a fake in tests). Emulation thread only. */
interface PackScriptHost {
    /** Loads main.lua from its raw bytes [source], seeds `store.*` with [store]; null when it worked, else why. */
    fun load(source: ByteArray, packDir: File, cartMap: CartMap, store: Map<String, Any?>): String?

    /** Replaces the script's `ui`; null or why it failed. */
    fun setUi(ui: Map<String, Any?>): String?

    fun update(frame: Long): ScriptResult

    /** `actions[name](args)`; writes are refused with [denyReason] unless it is null. */
    fun action(name: String, args: List<Any?>, denyReason: String?): ScriptResult

    /** The store as JSON if it changed since the last call. */
    fun takeStore(): String?

    /**
     * Frees the VM. Must be idempotent: the runtime may call it twice in a row, after a failed [load] (to clear what
     * it left behind before retrying), and when nothing is loaded.
     */
    fun unload()
}

/** Whether an action may change game memory right now (decided by the app: manifest, setting, consent, hardcore). */
sealed interface WriteDecision {
    data object Allowed : WriteDecision

    data class Denied(val reason: String) : WriteDecision

    /** The player hasn't answered for this pack and game: actions wait until they do. */
    data object Ask : WriteDecision
}

/** A pack ready to run; everything was read from disk already (the emulation thread does no file IO). */
class RuntimePack(
    val id: String,
    val dir: File,
    /** main.lua's raw bytes. */
    val source: ByteArray,
    val tickHz: Int,
    val cartMap: CartMap,
    val store: Map<String, Any?>,
    /**
     * The manifest's `writes`: the only actions that may change game memory (the others are refused their writes
     * without asking); null means every action may.
     */
    val writeActions: Set<String>? = null
)

/** What the runtime reports. Called on the emulation thread: hop threads before touching UI. Must not throw. */
interface RuntimeListener {
    fun onSnapshot(json: String)

    fun onActionResult(json: String)

    /** A failure to show, or null when the script is healthy again. */
    fun onFailure(failure: ScriptFailure?)

    fun onStoreChanged(packId: String, json: String)

    /** An action waits for the player's answer about changing the game (once per wait). */
    fun onConsentNeeded(packId: String)

    /** [CompanionRuntime.shutdown] ran: the script is unloaded and won't read its pack's files again. */
    fun onShutdown() = Unit
}
