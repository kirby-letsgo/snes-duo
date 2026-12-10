package com.kirbyletsgo.snesduo.companion

/**
 * The pack's script failed ([message] from Lua: an error, the instruction or time budget). While [paused] the script
 * no longer runs (three failures in a row) until the player taps Retry; otherwise the next tick retries by itself.
 * [switchedOff]: the game stopped the companion for good after it threw (paused, and Retry can't bring it back).
 */
data class ScriptFailure(val message: String, val paused: Boolean, val switchedOff: Boolean = false)
