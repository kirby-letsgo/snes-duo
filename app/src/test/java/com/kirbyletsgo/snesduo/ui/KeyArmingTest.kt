package com.kirbyletsgo.snesduo.ui

import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_BUTTON_A
import android.view.KeyEvent.KEYCODE_BUTTON_B
import android.view.KeyEvent.KEYCODE_VOLUME_UP
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyArmingTest {
    private val arming = KeyArming()

    @Test fun `controller keys are dropped until armed`() {
        assertFalse(arming.pass(KEYCODE_BUTTON_A, ACTION_DOWN, 0, armed = false))
        assertFalse(arming.pass(KEYCODE_BUTTON_A, ACTION_UP, 0, armed = false))
    }

    @Test fun `a key held from before arming stays dropped through its repeats and release`() {
        assertFalse(arming.pass(KEYCODE_BUTTON_A, ACTION_DOWN, 0, armed = false))
        assertFalse(arming.pass(KEYCODE_BUTTON_A, ACTION_DOWN, 5, armed = true))
        assertFalse(arming.pass(KEYCODE_BUTTON_A, ACTION_UP, 0, armed = true))
    }

    @Test fun `a fresh press after arming passes, down to up`() {
        assertTrue(arming.pass(KEYCODE_BUTTON_B, ACTION_DOWN, 0, armed = true))
        assertTrue(arming.pass(KEYCODE_BUTTON_B, ACTION_DOWN, 1, armed = true))
        assertTrue(arming.pass(KEYCODE_BUTTON_B, ACTION_UP, 0, armed = true))
        assertFalse(arming.pass(KEYCODE_BUTTON_B, ACTION_UP, 0, armed = true))
    }

    @Test fun `other keys (volume) always pass`() {
        assertTrue(arming.pass(KEYCODE_VOLUME_UP, ACTION_DOWN, 0, armed = false))
    }
}
