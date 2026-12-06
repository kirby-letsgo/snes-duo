package com.kirbyletsgo.snesduo.player

import android.view.KeyEvent
import kotlin.math.abs

/**
 * Stops phantom D-pad repeats from Android's joystick-to-D-pad synthesis. With the quick menu open the player leaves
 * joystick motion to Android, which turns a pushed hat/stick into repeating D-pad keys until it sees the stick centre.
 * If the menu closes while the stick is pushed, the game consumes the centring event and Android keeps repeating.
 * So: after the menu closes with the stick pushed, joystick motion also goes to Android until one centred event has
 * passed ([onMotion] returns true), and synthesized D-pad keys are dropped in the game meanwhile; in the menu,
 * synthesized repeats are dropped while the stick is actually centred. Main thread only. Pure.
 */
class JoystickKeyGuard {
    /** Whether the last joystick event (menu open or not) had hat and stick centred. */
    var centred = true
        private set

    /** The menu closed with the stick pushed: Android still thinks it is pushed. */
    private var handOff = false

    /** Records a joystick move. True: also hand this event to Android so its D-pad synthesis sees the stick. */
    fun onMotion(hatX: Float, hatY: Float, stickX: Float, stickY: Float): Boolean {
        centred = listOf(hatX, hatY, stickX, stickY).all { abs(it) < THRESHOLD }
        if (!handOff) return false
        if (centred) handOff = false
        return true
    }

    fun onMenuClosed() {
        handOff = !centred
    }

    /** A synthesized D-pad repeat with the stick centred is a phantom. */
    fun dropInMenu(keyCode: Int, synthesized: Boolean, repeatCount: Int): Boolean =
        synthesized && keyCode in DPAD_KEYS && repeatCount > 0 && centred

    /** Synthesized D-pad keys meant for the closed menu mustn't reach the game. */
    fun dropInGame(keyCode: Int, synthesized: Boolean): Boolean = synthesized && keyCode in DPAD_KEYS && handOff

    private companion object {
        /** Android's synthesis treats |value| >= 0.5 as a direction. */
        const val THRESHOLD = 0.5f
        val DPAD_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT
        )
    }
}
