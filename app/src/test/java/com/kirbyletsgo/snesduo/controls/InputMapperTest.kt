package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent.KEYCODE_BUTTON_A
import android.view.KeyEvent.KEYCODE_BUTTON_B
import android.view.KeyEvent.KEYCODE_BUTTON_L2
import android.view.KeyEvent.KEYCODE_BUTTON_MODE
import android.view.KeyEvent.KEYCODE_BUTTON_R1
import android.view.KeyEvent.KEYCODE_BUTTON_R2
import android.view.KeyEvent.KEYCODE_BUTTON_SELECT
import android.view.KeyEvent.KEYCODE_BUTTON_START
import android.view.KeyEvent.KEYCODE_BUTTON_X
import android.view.KeyEvent.KEYCODE_BUTTON_Y
import android.view.KeyEvent.KEYCODE_DPAD_UP
import android.view.KeyEvent.KEYCODE_VOLUME_UP
import com.kirbyletsgo.snesduo.engine.SnesButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputMapperTest {
    private val mapper = InputMapper()

    private fun withHotkeys(): InputMapper {
        val scheme = ControlScheme.DEFAULT
            .setHotkeyButton(KEYCODE_BUTTON_SELECT).let { (it as Change.Done).scheme }
            .assignAction(HotkeyAction.QUICK_SAVE, Binding.WithHotkey(KEYCODE_BUTTON_R1)).let {
                (it as Change.Done).scheme
            }
            .assignAction(HotkeyAction.EXIT, Binding.Single(KEYCODE_BUTTON_MODE)).let { (it as Change.Done).scheme }
        return InputMapper(scheme)
    }

    @Test fun `face buttons map by position`() {
        mapper.onKey(KEYCODE_BUTTON_A, true)
        assertEquals(SnesButtons.B, mapper.buttonsForFrame())
        mapper.onKey(KEYCODE_BUTTON_A, false)
        mapper.onKey(KEYCODE_BUTTON_B, true)
        mapper.onKey(KEYCODE_BUTTON_X, true)
        mapper.onKey(KEYCODE_BUTTON_Y, true)
        assertEquals(SnesButtons.A or SnesButtons.Y or SnesButtons.X, mapper.buttonsForFrame())
    }

    @Test fun `release clears the bit`() {
        mapper.onKey(KEYCODE_BUTTON_START, true)
        mapper.onKey(KEYCODE_BUTTON_START, false)
        assertEquals(0, mapper.buttonsForFrame())
    }

    @Test fun `unknown keys are left for the system`() {
        assertEquals(KeyResult.Ignored, mapper.onKey(KEYCODE_VOLUME_UP, true))
        assertEquals(KeyResult.Consumed, mapper.onKey(KEYCODE_DPAD_UP, true))
    }

    @Test fun `hat and left stick both drive the d-pad`() {
        mapper.onAxes(hatX = -1f, hatY = 0f, stickX = 0f, stickY = 0f)
        assertEquals(SnesButtons.LEFT, mapper.buttonsForFrame())
        mapper.onAxes(hatX = 0f, hatY = 0f, stickX = 0.8f, stickY = -0.8f)
        assertEquals(SnesButtons.RIGHT or SnesButtons.UP, mapper.buttonsForFrame())
        mapper.onAxes(hatX = 0f, hatY = 0f, stickX = 0.3f, stickY = 0.2f) // inside the dead zone
        assertEquals(0, mapper.buttonsForFrame())
    }

    @Test fun `axes combine with keys`() {
        mapper.onAxes(hatX = 0f, hatY = 1f, stickX = 0f, stickY = 0f)
        mapper.onKey(KEYCODE_BUTTON_R1, true)
        assertEquals(SnesButtons.DOWN or SnesButtons.R, mapper.buttonsForFrame())
    }

    @Test fun `R2 holds fast-forward and L2 holds rewind without reaching the game`() {
        assertEquals(KeyResult.Consumed, mapper.onKey(KEYCODE_BUTTON_R2, true))
        assertTrue(mapper.fastForward)
        mapper.onKey(KEYCODE_BUTTON_L2, true)
        assertTrue(mapper.rewind)
        assertEquals(0, mapper.buttonsForFrame())
        mapper.onKey(KEYCODE_BUTTON_R2, false)
        mapper.onKey(KEYCODE_BUTTON_L2, false)
        assertFalse(mapper.fastForward)
        assertFalse(mapper.rewind)
    }

    @Test fun `a single-key action fires once, on press`() {
        val m = withHotkeys()
        assertEquals(KeyResult.Action(HotkeyAction.EXIT), m.onKey(KEYCODE_BUTTON_MODE, true))
        assertEquals(KeyResult.Consumed, m.onKey(KEYCODE_BUTTON_MODE, false))
    }

    @Test fun `hotkey combo fires its action and nothing reaches the game`() {
        val m = withHotkeys()
        m.onKey(KEYCODE_BUTTON_SELECT, true)
        assertEquals(KeyResult.Action(HotkeyAction.QUICK_SAVE), m.onKey(KEYCODE_BUTTON_R1, true))
        assertEquals(KeyResult.Consumed, m.onKey(KEYCODE_BUTTON_A, true)) // no combo: swallowed
        assertEquals(0, m.buttonsForFrame())
        m.onKey(KEYCODE_BUTTON_SELECT, false)
        assertEquals(KeyResult.Consumed, m.onKey(KEYCODE_BUTTON_R1, false))
        assertEquals(KeyResult.Consumed, m.onKey(KEYCODE_BUTTON_A, false))
        assertEquals(0, m.buttonsForFrame()) // no Select tap after a combo
    }

    @Test fun `the hotkey button released alone taps its SNES button`() {
        val m = withHotkeys()
        m.onKey(KEYCODE_BUTTON_SELECT, true)
        assertEquals(0, m.buttonsForFrame())
        m.onKey(KEYCODE_BUTTON_SELECT, false)
        repeat(InputMapper.TAP_FRAMES) { assertEquals(SnesButtons.SELECT, m.buttonsForFrame()) }
        assertEquals(0, m.buttonsForFrame())
    }

    @Test fun `repeats are consumed without effect`() {
        val m = withHotkeys()
        assertEquals(KeyResult.Consumed, m.onKey(KEYCODE_BUTTON_MODE, true, repeatCount = 1))
        assertEquals(KeyResult.Ignored, m.onKey(KEYCODE_VOLUME_UP, true, repeatCount = 1))
    }

    @Test fun `releaseAll lifts keys, axes, holds and hotkey state`() {
        mapper.onKey(KEYCODE_BUTTON_R1, true)
        mapper.onKey(KEYCODE_BUTTON_R2, true)
        mapper.onAxes(hatX = -1f, hatY = 0f, stickX = 0f, stickY = 0f)
        mapper.releaseAll()
        assertEquals(0, mapper.buttonsForFrame())
        assertFalse(mapper.fastForward)
    }

    @Test fun `while the hotkey button is held unknown keys stay with the system`() {
        val m = withHotkeys()
        m.onKey(KEYCODE_BUTTON_SELECT, true)
        assertEquals(KeyResult.Ignored, m.onKey(KEYCODE_VOLUME_UP, true))
        assertEquals(KeyResult.Ignored, m.onKey(KEYCODE_VOLUME_UP, true, repeatCount = 1))
        m.onKey(KEYCODE_BUTTON_SELECT, false)
        // an unknown key alone was not a combo, so Select still taps
        repeat(InputMapper.TAP_FRAMES) { assertEquals(SnesButtons.SELECT, m.buttonsForFrame()) }
    }

    @Test fun `axes are ignored while the hotkey button is held`() {
        val m = withHotkeys()
        m.onKey(KEYCODE_BUTTON_SELECT, true)
        m.onAxes(hatX = -1f, hatY = 0f, stickX = 0f, stickY = 0f)
        assertEquals(0, m.buttonsForFrame())
        m.onKey(KEYCODE_BUTTON_SELECT, false)
        m.buttonsForFrame() // the tap
        assertEquals(SnesButtons.LEFT, m.buttonsForFrame() and SnesButtons.LEFT)
    }

    @Test fun `hat wins over the stick and opposite directions cancel`() {
        mapper.onAxes(hatX = -1f, hatY = 0f, stickX = 0.9f, stickY = 0f)
        assertEquals(SnesButtons.LEFT, mapper.buttonsForFrame())
        mapper.onAxes(hatX = 0f, hatY = 0f, stickX = 0f, stickY = 0f)
        mapper.onKey(android.view.KeyEvent.KEYCODE_DPAD_LEFT, true)
        mapper.onKey(android.view.KeyEvent.KEYCODE_DPAD_RIGHT, true)
        assertEquals(0, mapper.buttonsForFrame())
    }

    @Test fun `the stick has hysteresis`() {
        mapper.onAxes(0f, 0f, 0.4f, 0f)
        assertEquals(0, mapper.buttonsForFrame())
        mapper.onAxes(0f, 0f, 0.6f, 0f)
        assertEquals(SnesButtons.RIGHT, mapper.buttonsForFrame())
        mapper.onAxes(0f, 0f, 0.4f, 0f)
        assertEquals(SnesButtons.RIGHT, mapper.buttonsForFrame())
        mapper.onAxes(0f, 0f, 0.3f, 0f)
        assertEquals(0, mapper.buttonsForFrame())
    }

    @Test fun `axes of different devices merge`() {
        mapper.onAxes(0f, 0f, 0.9f, 0f, deviceId = 1)
        mapper.onAxes(0f, 0f, 0f, 0f, deviceId = 2) // an idle second pad
        assertEquals(SnesButtons.RIGHT, mapper.buttonsForFrame())
        mapper.onDeviceRemoved(1)
        assertEquals(0, mapper.buttonsForFrame())
    }

    @Test fun `right trigger axis holds fast-forward with hysteresis`() {
        mapper.onTriggers(0f, 0.4f)
        assertFalse(mapper.fastForward)
        mapper.onTriggers(0f, 0.6f)
        assertTrue(mapper.fastForward)
        mapper.onTriggers(0f, 0.4f)
        assertTrue(mapper.fastForward)
        mapper.onTriggers(0f, 0.3f)
        assertFalse(mapper.fastForward)
        assertEquals(0, mapper.buttonsForFrame())
    }

    @Test fun `left trigger axis holds rewind`() {
        mapper.onTriggers(0.9f, 0f)
        assertTrue(mapper.rewind)
        mapper.onTriggers(0f, 0f)
        assertFalse(mapper.rewind)
    }

    @Test fun `key and axis for one pull count once`() {
        assertEquals(KeyResult.Consumed, mapper.onKey(KEYCODE_BUTTON_R2, true))
        mapper.onTriggers(0f, 1f)
        assertTrue(mapper.fastForward)
        // The axis lets go first: the key still holds it.
        mapper.onTriggers(0f, 0f)
        assertTrue(mapper.fastForward)
        assertEquals(KeyResult.Consumed, mapper.onKey(KEYCODE_BUTTON_R2, false))
        assertFalse(mapper.fastForward)
    }

    @Test fun `a one-shot action on R2 fires once for key plus axis`() {
        val scheme = (
            ControlScheme.DEFAULT.assignAction(HotkeyAction.QUICK_SAVE, Binding.Single(KEYCODE_BUTTON_R2))
                as Change.Done
            ).scheme
        val m = InputMapper(scheme)
        assertEquals(listOf(HotkeyAction.QUICK_SAVE), m.onTriggers(0f, 1f))
        assertEquals(KeyResult.Consumed, m.onKey(KEYCODE_BUTTON_R2, true))
        assertEquals(emptyList<HotkeyAction>(), m.onTriggers(0f, 1f))
        m.onKey(KEYCODE_BUTTON_R2, false)
        assertEquals(emptyList<HotkeyAction>(), m.onTriggers(0f, 0f))
        assertEquals(listOf(HotkeyAction.QUICK_SAVE), m.onTriggers(0f, 1f))
    }

    @Test fun `trigger axes are tracked per device`() {
        mapper.onTriggers(0f, 1f, deviceId = 1)
        mapper.onTriggers(0f, 0f, deviceId = 2)
        assertTrue(mapper.fastForward)
        mapper.onDeviceRemoved(1)
        assertFalse(mapper.fastForward)
    }

    @Test fun `a trigger mapped to a SNES button presses it`() {
        val scheme = (ControlScheme.DEFAULT.assignButton(SnesButtons.R, KEYCODE_BUTTON_R2) as Change.Done).scheme
        val m = InputMapper(scheme)
        m.onTriggers(0f, 1f)
        assertEquals(SnesButtons.R, m.buttonsForFrame())
        m.onTriggers(0f, 0f)
        assertEquals(0, m.buttonsForFrame())
    }

    @Test fun `release all forgets trigger state`() {
        mapper.onTriggers(0f, 1f)
        mapper.onKey(KEYCODE_BUTTON_L2, true)
        mapper.releaseAll()
        assertFalse(mapper.fastForward)
        assertFalse(mapper.rewind)
        mapper.onTriggers(0f, 1f)
        assertTrue(mapper.fastForward)
    }
}
