package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent.KEYCODE_BUTTON_A
import com.kirbyletsgo.snesduo.engine.SnesButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControlTextsTest {
    @Test fun `moves are described`() {
        assertEquals("SNES A moved to A", ControlTexts.moved(Moved(KEYCODE_BUTTON_A, Target.Button(SnesButtons.A))))
        assertEquals(
            "Fast-forward (hold) is now unassigned",
            ControlTexts.moved(Moved(0, Target.Action(HotkeyAction.FAST_FORWARD)))
        )
        assertNull(ControlTexts.moved(null))
    }

    @Test fun `unassigned actions are listed`() {
        assertNull(ControlTexts.unassigned(emptyList()))
        assertEquals(
            "Unassigned: Quick save, Exit game",
            ControlTexts.unassigned(listOf(HotkeyAction.QUICK_SAVE, HotkeyAction.EXIT))
        )
    }

    @Test fun `every refusal has a message`() {
        Refusal.entries.forEach { assertTrue(ControlTexts.refusal(it).isNotBlank()) }
    }

    @Test fun `capture prompts`() {
        assertEquals("Press a button for SNES B", ControlTexts.captureTitle(CaptureTarget.Button(SnesButtons.B)))
        assertEquals(
            "Press a button for Quick save",
            ControlTexts.captureTitle(CaptureTarget.Action(HotkeyAction.QUICK_SAVE))
        )
        assertEquals("Press the hotkey button", ControlTexts.captureTitle(CaptureTarget.HotkeyButton))
    }
}
