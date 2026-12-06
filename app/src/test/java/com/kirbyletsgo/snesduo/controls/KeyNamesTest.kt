package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent.KEYCODE_BUTTON_A
import android.view.KeyEvent.KEYCODE_BUTTON_R2
import android.view.KeyEvent.KEYCODE_BUTTON_SELECT
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import com.kirbyletsgo.snesduo.engine.SnesButtons
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyNamesTest {
    @Test fun `key names`() {
        assertEquals("A", KeyNames.name(KEYCODE_BUTTON_A))
        assertEquals("R2", KeyNames.name(KEYCODE_BUTTON_R2))
        assertEquals("Left", KeyNames.name(KEYCODE_DPAD_LEFT))
        assertEquals("Key 999", KeyNames.name(999)) // KeyEvent.keyCodeToString is unavailable on the JVM
    }

    @Test fun `SNES buttons and actions`() {
        assertEquals("B", KeyNames.gameButton(SnesButtons.B))
        assertEquals("Select", KeyNames.gameButton(SnesButtons.SELECT))
        assertEquals("Fast-forward (hold)", KeyNames.actionName(HotkeyAction.FAST_FORWARD))
        assertEquals("Previous slot", KeyNames.actionName(HotkeyAction.PREV_SLOT))
    }

    @Test fun `describe bindings`() {
        assertEquals("Not set", KeyNames.describe(null, null, "Not set"))
        assertEquals("R2", KeyNames.describe(Binding.Single(KEYCODE_BUTTON_R2), null, "Not set"))
        assertEquals("Select + A", KeyNames.describe(Binding.WithHotkey(KEYCODE_BUTTON_A), KEYCODE_BUTTON_SELECT, "-"))
    }
}
