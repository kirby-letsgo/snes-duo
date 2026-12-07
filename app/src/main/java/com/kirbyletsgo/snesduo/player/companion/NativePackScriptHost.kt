package com.kirbyletsgo.snesduo.player.companion

import com.kirbyletsgo.snesduo.companion.runtime.CartMap
import com.kirbyletsgo.snesduo.companion.runtime.PackScriptHost
import com.kirbyletsgo.snesduo.companion.runtime.ScriptResult
import com.kirbyletsgo.snesduo.engine.NativeScript
import java.io.File

/**
 * [PackScriptHost] over the native sandbox (engine `NativeScript`, one script per process). Emulation thread only,
 * with a game loaded (the script reads its memory). [unload] is idempotent and safe after a failed load
 * (`sd_script_unload` only closes a VM that exists).
 */
object NativePackScriptHost : PackScriptHost {
    override fun load(source: ByteArray, packDir: File, cartMap: CartMap, store: Map<String, Any?>): String? {
        if (!NativeScript.load(source, packDir.absolutePath, cartMap.code)) {
            return NativeScript.lastError().ifEmpty { "main.lua couldn't be loaded" }
        }
        if (store.isNotEmpty() && !NativeScript.loadStore(store.keys.toTypedArray(), values(store))) {
            return NativeScript.lastError().ifEmpty { "the saved store couldn't be loaded" }.also { unload() }
        }
        return null
    }

    override fun setUi(ui: Map<String, Any?>): String? = if (NativeScript.setUi(ui.keys.toTypedArray(), values(ui))) {
        null
    } else {
        NativeScript.lastError().ifEmpty { "ui couldn't be set" }
    }

    override fun update(frame: Long): ScriptResult = NativeScript.tick(frame)?.let { ScriptResult.Ok(it) }
        ?: ScriptResult.Failed(NativeScript.lastError().ifEmpty { "update() failed" })

    override fun action(name: String, args: List<Any?>, denyReason: String?): ScriptResult {
        val json = NativeScript.action(name, args.map(LuaValues::scalar).toTypedArray(), denyReason)
        if (json != null) return ScriptResult.Ok(json)
        val error = NativeScript.lastError()
        return if (error.isEmpty()) ScriptResult.Ok(null) else ScriptResult.Failed(error)
    }

    override fun takeStore(): String? = NativeScript.takeStore()

    override fun unload() = NativeScript.unload()

    private fun values(map: Map<String, Any?>): Array<Any?> = map.values.map(LuaValues::scalar).toTypedArray()
}
