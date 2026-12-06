package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent.KEYCODE_BACK
import android.view.KeyEvent.KEYCODE_BUTTON_R1
import android.view.KeyEvent.KEYCODE_BUTTON_SELECT
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyCaptureTest {
    @Test fun `a single key is captured on release`() {
        val c = KeyCapture(hotkeyButton = null, allowCombo = false)
        assertEquals(KeyCapture.Outcome.Waiting, c.onKey(KEYCODE_BUTTON_R1, true, 0))
        assertEquals(
            KeyCapture.Outcome.Captured(Binding.Single(KEYCODE_BUTTON_R1)),
            c.onKey(KEYCODE_BUTTON_R1, false, 100)
        )
    }

    @Test fun `hotkey plus a button is captured as a combo`() {
        val c = KeyCapture(hotkeyButton = KEYCODE_BUTTON_SELECT, allowCombo = true)
        c.onKey(KEYCODE_BUTTON_SELECT, true, 0)
        c.onKey(KEYCODE_BUTTON_R1, true, 50)
        assertEquals(
            KeyCapture.Outcome.Captured(Binding.WithHotkey(KEYCODE_BUTTON_R1)),
            c.onKey(KEYCODE_BUTTON_R1, false, 100)
        )
    }

    @Test fun `button rows ignore the hotkey and capture the first key`() {
        val c = KeyCapture(hotkeyButton = KEYCODE_BUTTON_SELECT, allowCombo = false)
        c.onKey(KEYCODE_BUTTON_SELECT, true, 0)
        c.onKey(KEYCODE_BUTTON_R1, true, 50)
        assertEquals(
            KeyCapture.Outcome.Captured(Binding.Single(KEYCODE_BUTTON_SELECT)),
            c.onKey(KEYCODE_BUTTON_R1, false, 100)
        )
    }

    @Test fun `back cancels`() {
        val c = KeyCapture(hotkeyButton = null, allowCombo = true)
        assertEquals(KeyCapture.Outcome.Cancelled, c.onKey(KEYCODE_BACK, true, 0))
    }

    @Test fun `holding a key cancels, by key or by clock`() {
        val c = KeyCapture(hotkeyButton = null, allowCombo = false, cancelAfterMs = 2000)
        c.onKey(KEYCODE_BUTTON_R1, true, 0)
        assertEquals(KeyCapture.Outcome.Waiting, c.onTick(1999))
        assertEquals(KeyCapture.Outcome.Cancelled, c.onTick(2000))
        assertEquals(KeyCapture.Outcome.Cancelled, c.onKey(KEYCODE_BUTTON_R1, false, 2500))
    }

    @Test fun `a stray release before any press is ignored`() {
        val c = KeyCapture(hotkeyButton = null, allowCombo = false)
        assertEquals(KeyCapture.Outcome.Waiting, c.onKey(KEYCODE_BUTTON_R1, false, 0))
    }

    @Test fun `key repeats are ignored`() {
        val c = KeyCapture(hotkeyButton = null, allowCombo = false)
        assertEquals(KeyCapture.Outcome.Waiting, c.onKey(KEYCODE_BUTTON_R1, true, 0, repeatCount = 1))
        assertEquals(KeyCapture.Outcome.Waiting, c.onKey(KEYCODE_BUTTON_R1, false, 50))
        c.onKey(KEYCODE_BUTTON_R1, true, 100)
        assertEquals(KeyCapture.Outcome.Waiting, c.onKey(KEYCODE_BUTTON_R1, true, 150, repeatCount = 2))
        assertEquals(
            KeyCapture.Outcome.Captured(Binding.Single(KEYCODE_BUTTON_R1)),
            c.onKey(KEYCODE_BUTTON_R1, false, 200)
        )
    }
}
