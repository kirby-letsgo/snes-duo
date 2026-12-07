package com.kirbyletsgo.snesduo.ui

import android.view.KeyEvent

/**
 * Keeps controller presses meant for something else from answering a dialog that just appeared: until the dialog is
 * armed every controller key is dropped, and afterwards a key passes only from a fresh press (a down with no repeats
 * seen after arming) to its release. A button held since before the dialog, its repeats and its release are dropped,
 * so they can't click anything. Other keys (volume) always pass. Main thread only.
 */
class KeyArming {
    private val pressed = mutableSetOf<Int>()

    /** Whether to hand this key event to the dialog. */
    fun pass(keyCode: Int, action: Int, repeatCount: Int, armed: Boolean): Boolean {
        if (!isControllerKey(keyCode)) return true
        return when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (armed && repeatCount == 0) pressed += keyCode
                keyCode in pressed
            }
            KeyEvent.ACTION_UP -> pressed.remove(keyCode)
            else -> false
        }
    }

    private fun isControllerKey(code: Int): Boolean =
        code in GAMEPAD_BUTTONS || code in NUMBERED_BUTTONS || code in NAVIGATION

    private companion object {
        val GAMEPAD_BUTTONS = KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_MODE
        val NUMBERED_BUTTONS = KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_16
        val NAVIGATION = setOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BACK
        )
    }
}
