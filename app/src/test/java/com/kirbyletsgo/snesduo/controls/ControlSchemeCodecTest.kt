package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent.KEYCODE_BACK
import android.view.KeyEvent.KEYCODE_BUTTON_A
import android.view.KeyEvent.KEYCODE_BUTTON_L2
import android.view.KeyEvent.KEYCODE_BUTTON_MODE
import android.view.KeyEvent.KEYCODE_BUTTON_R1
import android.view.KeyEvent.KEYCODE_BUTTON_R2
import android.view.KeyEvent.KEYCODE_BUTTON_SELECT
import com.kirbyletsgo.snesduo.engine.SnesButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControlSchemeCodecTest {
    private val default = ControlScheme.DEFAULT

    @Test fun `default round-trips`() {
        assertEquals(default, ControlSchemeCodec.decode(ControlSchemeCodec.encode(default)))
    }

    @Test fun `a customised scheme round-trips, including an unassigned default`() {
        val custom = ControlScheme(
            buttons = default.buttons,
            hotkeyButton = KEYCODE_BUTTON_SELECT,
            actions = mapOf(
                HotkeyAction.QUICK_SAVE to Binding.WithHotkey(KEYCODE_BUTTON_R1),
                HotkeyAction.EXIT to Binding.Single(KEYCODE_BUTTON_MODE)
            )
        )
        assertEquals(custom, ControlSchemeCodec.decode(ControlSchemeCodec.encode(custom)))
    }

    @Test fun `missing or foreign text is the default`() {
        assertEquals(default, ControlSchemeCodec.decode(null))
        assertEquals(default, ControlSchemeCodec.decode(""))
        assertEquals(default, ControlSchemeCodec.decode("{\"json\":true}"))
        assertEquals(default, ControlSchemeCodec.decode("v=99;b.B=1"))
    }

    @Test fun `broken buttons fall back to the default buttons only`() {
        val text = ControlSchemeCodec.encode(default.copy(hotkeyButton = KEYCODE_BUTTON_MODE))
            .replace("b.A=${default.buttons[SnesButtons.A]}", "b.A=$KEYCODE_BUTTON_A")
        val decoded = ControlSchemeCodec.decode(text) // B and A on the same key
        assertEquals(default.buttons, decoded.buttons)
        assertEquals(KEYCODE_BUTTON_MODE, decoded.hotkeyButton)
    }

    @Test fun `a stored scheme without a hotkey button keeps none (new defaults don't overwrite it)`() {
        val old = default.setHotkeyButton(null) as Change.Done
        val decoded = ControlSchemeCodec.decode(ControlSchemeCodec.encode(old.scheme))
        assertNull(decoded.hotkeyButton)
        assertEquals(old.scheme.actions, decoded.actions)
        assertNull(decoded.actions[HotkeyAction.QUICK_SAVE])
    }

    @Test fun `invalid actions are dropped`() {
        val base = ControlSchemeCodec.encode(default.copy(hotkeyButton = null, actions = emptyMap()))
        val actions = "a.QUICK_SAVE=s$KEYCODE_BUTTON_A;a.QUICK_LOAD=h$KEYCODE_BUTTON_R1;" +
            "a.EXIT=s$KEYCODE_BACK;a.NEXT_SLOT=x5"
        val text = "$base;$actions"
        val decoded = ControlSchemeCodec.decode(text)
        assertNull(decoded.actions[HotkeyAction.QUICK_SAVE]) // a game button's key
        assertNull(decoded.actions[HotkeyAction.QUICK_LOAD]) // combo without a hotkey button
        assertNull(decoded.actions[HotkeyAction.EXIT]) // back
        assertNull(decoded.actions[HotkeyAction.NEXT_SLOT]) // garbage
    }

    @Test fun `two actions on one key keep only the first`() {
        val base = ControlSchemeCodec.encode(default.copy(actions = emptyMap()))
        val both = "a.QUICK_SAVE=s$KEYCODE_BUTTON_MODE;a.EXIT=s$KEYCODE_BUTTON_MODE"
        val decoded = ControlSchemeCodec.decode("$base;$both")
        assertEquals(mapOf(HotkeyAction.QUICK_SAVE to Binding.Single(KEYCODE_BUTTON_MODE)), decoded.actions)
    }

    @Test fun `without the actions marker the default actions apply`() {
        val text = ControlSchemeCodec.encode(default).split(';').filterNot { it.startsWith("a") }.joinToString(";")
        assertEquals(default.actions, ControlSchemeCodec.decode(text).actions)
    }

    @Test fun `default actions that clash with the buttons are dropped too`() {
        val change = ControlScheme.DEFAULT.assignButton(SnesButtons.B, KEYCODE_BUTTON_R2) as Change.Done
        val buttons = change.scheme.buttons
        val text = ControlSchemeCodec.encode(ControlScheme(buttons, null, emptyMap()))
            .split(';').filterNot { it.startsWith("a") }.joinToString(";")
        val decoded = ControlSchemeCodec.decode(text)
        assertNull(decoded.actions[HotkeyAction.FAST_FORWARD]) // R2 is a SNES button now
        assertEquals(Binding.Single(KEYCODE_BUTTON_L2), decoded.actions[HotkeyAction.REWIND])
    }
}
