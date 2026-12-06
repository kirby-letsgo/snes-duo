package com.kirbyletsgo.snesduo.player

import android.view.KeyEvent.KEYCODE_BUTTON_A
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_UP
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JoystickKeyGuardTest {
    private val guard = JoystickKeyGuard()

    @Test fun `nothing is handed off or dropped normally`() {
        assertFalse(guard.onMotion(0f, 0f, 0.9f, 0f))
        assertFalse(guard.onMotion(0f, 0f, 0f, 0f))
        assertFalse(guard.dropInGame(KEYCODE_DPAD_UP, synthesized = true))
    }

    @Test fun `menu drops synthesized repeats only while the stick is centred`() {
        guard.onMotion(0f, 0f, 0f, 0f)
        assertTrue(guard.dropInMenu(KEYCODE_DPAD_DOWN, synthesized = true, repeatCount = 3))
        assertFalse(guard.dropInMenu(KEYCODE_DPAD_DOWN, synthesized = true, repeatCount = 0))
        assertFalse(guard.dropInMenu(KEYCODE_DPAD_DOWN, synthesized = false, repeatCount = 3))
        assertFalse(guard.dropInMenu(KEYCODE_BUTTON_A, synthesized = true, repeatCount = 3))
        guard.onMotion(0f, 0.8f, 0f, 0f)
        assertFalse(guard.dropInMenu(KEYCODE_DPAD_DOWN, synthesized = true, repeatCount = 3))
    }

    @Test fun `closing the menu with the stick pushed hands motion to Android until it centres`() {
        guard.onMotion(0f, 0f, 0f, -1f)
        guard.onMenuClosed()
        assertTrue(guard.dropInGame(KEYCODE_DPAD_UP, synthesized = true))
        assertFalse(guard.dropInGame(KEYCODE_DPAD_UP, synthesized = false))
        assertTrue(guard.onMotion(0f, 0f, 0f, -0.7f))
        assertTrue(guard.onMotion(0f, 0f, 0.1f, 0.2f)) // the centring event itself goes to Android
        assertFalse(guard.onMotion(0f, 0f, 0f, 0f))
        assertFalse(guard.dropInGame(KEYCODE_DPAD_UP, synthesized = true))
    }

    @Test fun `closing the menu with the stick centred needs no hand-off`() {
        guard.onMotion(0f, 0f, 0f, 0f)
        guard.onMenuClosed()
        assertFalse(guard.onMotion(0f, 0f, 1f, 0f))
        assertFalse(guard.dropInGame(KEYCODE_DPAD_UP, synthesized = true))
    }

    @Test fun `a pushed hat counts as off-centre`() {
        guard.onMotion(-1f, 0f, 0f, 0f)
        assertFalse(guard.centred)
        guard.onMenuClosed()
        assertTrue(guard.onMotion(0f, 0f, 0f, 0f))
        assertTrue(guard.centred)
    }
}
