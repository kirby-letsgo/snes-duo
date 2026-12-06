package com.kirbyletsgo.snesduo.player

import android.view.KeyEvent
import com.kirbyletsgo.snesduo.engine.SnesButtons

/** Held SNES buttons. Written on the UI thread, read on the emulation thread. */
class InputState {
    @Volatile private var keys = 0

    @Volatile private var hat = 0

    val buttons: Int get() = keys or hat

    /** Returns true when [keyCode] is a game button (the event is consumed). */
    fun onKey(keyCode: Int, down: Boolean): Boolean {
        val bit = KEY_MAP[keyCode] ?: return false
        keys = if (down) keys or bit else keys and bit.inv()
        return true
    }

    /** D-pad reported as a hat axis (AXIS_HAT_X / AXIS_HAT_Y, each -1..1). */
    fun onHat(x: Float, y: Float) {
        hat = (if (x < -HAT_THRESHOLD) SnesButtons.LEFT else 0) or
            (if (x > HAT_THRESHOLD) SnesButtons.RIGHT else 0) or
            (if (y < -HAT_THRESHOLD) SnesButtons.UP else 0) or
            (if (y > HAT_THRESHOLD) SnesButtons.DOWN else 0)
    }

    /** Releases everything, e.g. when the window loses focus and key-up events would be missed. */
    fun clear() {
        keys = 0
        hat = 0
    }

    private companion object {
        const val HAT_THRESHOLD = 0.5f
        val KEY_MAP = mapOf(
            KeyEvent.KEYCODE_BUTTON_A to SnesButtons.B,
            KeyEvent.KEYCODE_BUTTON_B to SnesButtons.A,
            KeyEvent.KEYCODE_BUTTON_X to SnesButtons.Y,
            KeyEvent.KEYCODE_BUTTON_Y to SnesButtons.X,
            KeyEvent.KEYCODE_BUTTON_L1 to SnesButtons.L,
            KeyEvent.KEYCODE_BUTTON_R1 to SnesButtons.R,
            KeyEvent.KEYCODE_BUTTON_START to SnesButtons.START,
            KeyEvent.KEYCODE_BUTTON_SELECT to SnesButtons.SELECT,
            KeyEvent.KEYCODE_DPAD_UP to SnesButtons.UP,
            KeyEvent.KEYCODE_DPAD_DOWN to SnesButtons.DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT to SnesButtons.LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT to SnesButtons.RIGHT
        )
    }
}
