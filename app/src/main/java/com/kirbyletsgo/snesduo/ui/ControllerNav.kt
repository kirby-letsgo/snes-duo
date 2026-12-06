package com.kirbyletsgo.snesduo.ui

import android.view.KeyEvent

/**
 * Lets a gamepad drive menus: Compose clicks on DPAD_CENTER/ENTER, not on gamepad A, and only BACK goes back.
 * Activities with menus pass their key events through [translate].
 */
object ControllerNav {
    fun navigationKeyFor(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_DPAD_CENTER
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BACK
        else -> null
    }

    fun translate(event: KeyEvent): KeyEvent {
        val code = navigationKeyFor(event.keyCode) ?: return event
        return KeyEvent(
            event.downTime, event.eventTime, event.action, code, event.repeatCount,
            event.metaState, event.deviceId, event.scanCode, event.flags, event.source
        )
    }
}
