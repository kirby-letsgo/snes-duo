package com.kirbyletsgo.snesduo.ui

import android.view.KeyEvent

/**
 * Lets a gamepad drive menus: Compose clicks on DPAD_CENTER/ENTER, not on gamepad A, and only BACK goes back.
 * Start also confirms (Start = play). Activities with menus pass their key events through [translate], and swallow
 * gamepad buttons nothing handled: Android's default key map would otherwise turn them into BACK, DPAD_CENTER or MENU.
 */
object ControllerNav {
    fun navigationKeyFor(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_START -> KeyEvent.KEYCODE_DPAD_CENTER
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BACK
        else -> null
    }

    /**
     * The one key-dispatch rule for menu activities: pass [event] translated to [superDispatch] (the activity's
     * `super.dispatchKeyEvent`), and swallow gamepad buttons it didn't handle.
     */
    fun dispatch(event: KeyEvent, superDispatch: (KeyEvent) -> Boolean): Boolean =
        superDispatch(translate(event)) || KeyEvent.isGamepadButton(event.keyCode)

    fun translate(event: KeyEvent): KeyEvent {
        val code = navigationKeyFor(event.keyCode) ?: return event
        return KeyEvent(
            event.downTime, event.eventTime, event.action, code, event.repeatCount,
            event.metaState, event.deviceId, event.scanCode, event.flags, event.source
        )
    }
}
