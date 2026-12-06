// Adapted from gba-duo (khumam, GPL v3).
package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent
import com.kirbyletsgo.snesduo.engine.SnesButtons

/** Names a player would recognise for built-in buttons, SNES buttons and actions. Pure. */
object KeyNames {
    private val KEYS = mapOf(
        KeyEvent.KEYCODE_BUTTON_A to "A",
        KeyEvent.KEYCODE_BUTTON_B to "B",
        KeyEvent.KEYCODE_BUTTON_X to "X",
        KeyEvent.KEYCODE_BUTTON_Y to "Y",
        KeyEvent.KEYCODE_BUTTON_L1 to "L1",
        KeyEvent.KEYCODE_BUTTON_R1 to "R1",
        KeyEvent.KEYCODE_BUTTON_L2 to "L2",
        KeyEvent.KEYCODE_BUTTON_R2 to "R2",
        KeyEvent.KEYCODE_BUTTON_THUMBL to "L3",
        KeyEvent.KEYCODE_BUTTON_THUMBR to "R3",
        KeyEvent.KEYCODE_BUTTON_START to "Start",
        KeyEvent.KEYCODE_BUTTON_SELECT to "Select",
        KeyEvent.KEYCODE_BUTTON_MODE to "Home",
        KeyEvent.KEYCODE_DPAD_UP to "Up",
        KeyEvent.KEYCODE_DPAD_DOWN to "Down",
        KeyEvent.KEYCODE_DPAD_LEFT to "Left",
        KeyEvent.KEYCODE_DPAD_RIGHT to "Right"
    )

    private val SNES = mapOf(
        SnesButtons.B to "B", SnesButtons.A to "A", SnesButtons.Y to "Y", SnesButtons.X to "X",
        SnesButtons.L to "L", SnesButtons.R to "R", SnesButtons.START to "Start", SnesButtons.SELECT to "Select",
        SnesButtons.UP to "Up", SnesButtons.DOWN to "Down", SnesButtons.LEFT to "Left", SnesButtons.RIGHT to "Right"
    )

    private val ACTIONS = mapOf(
        HotkeyAction.FAST_FORWARD to "Fast-forward (hold)",
        HotkeyAction.REWIND to "Rewind (hold)",
        HotkeyAction.QUICK_SAVE to "Quick save",
        HotkeyAction.QUICK_LOAD to "Quick load",
        HotkeyAction.NEXT_SLOT to "Next slot",
        HotkeyAction.PREV_SLOT to "Previous slot",
        HotkeyAction.EXIT to "Exit game"
    )

    fun name(keyCode: Int): String = KEYS[keyCode] ?: fallback(keyCode)

    fun gameButton(bit: Int): String = SNES[bit] ?: "?"

    fun actionName(action: HotkeyAction): String = ACTIONS.getValue(action)

    /** "R1", "Select + R1", or [notSet] for no binding. */
    fun describe(binding: Binding?, hotkeyButton: Int?, notSet: String): String = when (binding) {
        null -> notSet
        is Binding.Single -> name(binding.keyCode)
        is Binding.WithHotkey -> (hotkeyButton?.let { name(it) + " + " } ?: "") + name(binding.keyCode)
    }

    private fun fallback(keyCode: Int): String {
        val raw = runCatching { KeyEvent.keyCodeToString(keyCode) }.getOrNull()
        if (raw == null || !raw.startsWith("KEYCODE_")) return "Key $keyCode"
        return raw.removePrefix("KEYCODE_").lowercase().split('_')
            .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
    }
}
