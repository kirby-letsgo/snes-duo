package com.kirbyletsgo.snesduo.engine

/**
 * JNI facade over the companion pack's Lua sandbox (pack_script.c). One script at a time, process-wide. Call
 * everything from the emulation thread, between frames (the game's memory is read directly).
 *
 * Pack Lua differs from stock Lua 5.4: no io/os/debug/package/coroutine/load*, `setmetatable` refuses `__gc`,
 * weak keys are ignored (`__mode = "k"` keeps keys strong; `"v"` works), patterns are at most 4 KiB, objects
 * print with a per-load id instead of an address (`%p` is refused), strings over 256 bytes don't convert to numbers,
 * and `mem.write8/16` refuse out-of-range values.
 */
object NativeScript {
    init {
        System.loadLibrary("snesduo")
    }

    // sd_cart_map in sd_bus.h.
    const val CART_NONE = 0
    const val CART_LOROM = 1
    const val CART_HIROM = 2
    const val CART_SA1 = 3
    const val CART_SUPERFX = 4

    /**
     * Loads main.lua from its raw file bytes [source] (Lua text; modules are read from [packDir]) against the loaded
     * game's memory; false with [lastError] on failure. Strings passed to the script arrive as standard UTF-8.
     */
    external fun load(source: ByteArray, packDir: String, cartMap: Int): Boolean

    /** `update(ui)` at emulated frame [frame]: its table as JSON, or null ([lastError] says why). */
    external fun tick(frame: Long): String?

    /**
     * `actions[name](args...)`; [args] holds String/Long/Int/Double/Boolean/null (at most 16 used; anything else
     * becomes nil). Writes may happen only when [denyReason] is null; otherwise `mem.write*` returns false and
     * [denyReason]. The returned table as JSON, or null (no table; an error when [lastError] isn't empty).
     */
    external fun action(name: String, args: Array<Any?>, denyReason: String?): String?

    /** Replaces the script's `ui` table. */
    external fun setUi(keys: Array<String>, values: Array<Any?>): Boolean

    /** Replaces the store with these entries (invalid ones dropped). */
    external fun loadStore(keys: Array<String>, values: Array<Any?>): Boolean

    /** The store as JSON when `store.set` changed it since the last call, else null. */
    external fun takeStore(): String?

    /** Why the last call failed; "" when it didn't. */
    external fun lastError(): String

    external fun unload()
}
