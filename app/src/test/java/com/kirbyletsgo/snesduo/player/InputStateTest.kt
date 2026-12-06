package com.kirbyletsgo.snesduo.player

import android.view.KeyEvent
import com.kirbyletsgo.snesduo.engine.SnesButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputStateTest {
    private val input = InputState()

    @Test fun `face buttons map by position`() {
        input.onKey(KeyEvent.KEYCODE_BUTTON_A, true)
        assertEquals(SnesButtons.B, input.buttons)
        input.onKey(KeyEvent.KEYCODE_BUTTON_A, false)
        input.onKey(KeyEvent.KEYCODE_BUTTON_B, true)
        input.onKey(KeyEvent.KEYCODE_BUTTON_X, true)
        input.onKey(KeyEvent.KEYCODE_BUTTON_Y, true)
        assertEquals(SnesButtons.A or SnesButtons.Y or SnesButtons.X, input.buttons)
    }

    @Test fun `release clears the bit`() {
        input.onKey(KeyEvent.KEYCODE_BUTTON_START, true)
        input.onKey(KeyEvent.KEYCODE_BUTTON_START, false)
        assertEquals(0, input.buttons)
    }

    @Test fun `unknown keys are not handled`() {
        assertFalse(input.onKey(KeyEvent.KEYCODE_VOLUME_UP, true))
        assertTrue(input.onKey(KeyEvent.KEYCODE_DPAD_UP, true))
    }

    @Test fun `hat maps to dpad and combines with keys`() {
        input.onHat(-1f, 0f)
        assertEquals(SnesButtons.LEFT, input.buttons)
        input.onHat(0f, 1f)
        input.onKey(KeyEvent.KEYCODE_BUTTON_R1, true)
        assertEquals(SnesButtons.DOWN or SnesButtons.R, input.buttons)
        input.onHat(0f, 0f)
        assertEquals(SnesButtons.R, input.buttons)
    }

    @Test fun `clear releases keys and hat`() {
        input.onKey(KeyEvent.KEYCODE_BUTTON_R1, true)
        input.onHat(-1f, 0f)
        input.clear()
        assertEquals(0, input.buttons)
    }
}
