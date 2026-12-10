package com.kirbyletsgo.snesduo.player.menu

import android.view.KeyEvent.KEYCODE_BUTTON_MODE
import com.kirbyletsgo.snesduo.achievements.AchievementRow
import com.kirbyletsgo.snesduo.achievements.RaTexts
import com.kirbyletsgo.snesduo.controls.Binding
import com.kirbyletsgo.snesduo.controls.ControlScheme
import com.kirbyletsgo.snesduo.controls.HotkeyAction
import com.kirbyletsgo.snesduo.player.AspectMode
import com.kirbyletsgo.snesduo.saves.SlotInfo
import com.kirbyletsgo.snesduo.saves.StateSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MenuLabelsTest {
    private val format: (Long) -> String = { "t$it" }

    @Test fun `item labels`() {
        assertEquals("Fast-forward speed: 3×", MenuLabels.label(MenuItem.FastForward(3), format))
        assertEquals("Aspect: 8:7 (pixel-perfect)", MenuLabels.label(MenuItem.Aspect(AspectMode.PIXEL_PERFECT), format))
        assertEquals("Integer scaling: On", MenuLabels.label(MenuItem.IntegerScale(true), format))
        assertEquals("Slot 4 — t99", MenuLabels.label(MenuItem.Slot(SlotInfo(4, 99L)), format))
        assertEquals("Slot 5 — empty", MenuLabels.label(MenuItem.Slot(SlotInfo(5, null)), format))
        assertEquals(
            "Before a pack changed the game — t8",
            MenuLabels.label(MenuItem.Slot(SlotInfo(StateSlots.SAFETY, 8L)), format)
        )
        assertEquals(
            "Before a pack changed the game (previous session) — t7",
            MenuLabels.label(MenuItem.Slot(SlotInfo(StateSlots.SAFETY_PREVIOUS, 7L)), format)
        )
    }

    @Test fun `page titles`() {
        assertEquals("Paused", MenuLabels.title(MenuPage.MAIN))
        assertEquals("Load state", MenuLabels.title(MenuPage.LOAD))
    }

    @Test fun `quit confirm`() {
        assertEquals("Quit the game?", MenuLabels.title(MenuPage.QUIT))
        assertEquals("Quit", MenuLabels.label(MenuItem.ConfirmQuit, format))
        assertEquals("Cancel", MenuLabels.label(MenuItem.Back, format))
        val state = QuickMenuState(MenuPage.QUIT, listOf(MenuItem.ConfirmQuit, MenuItem.Back), 1)
        assertEquals(MenuLabels.QUIT_WARNING, MenuLabels.note(state, "hint", null))
    }

    @Test fun `the main page notes the quick save and load hotkeys from the controls`() {
        val default = ControlScheme.DEFAULT
        assertEquals("Select + R1 save · Select + L1 load", MenuLabels.hotkeyHint(default))
        val main = QuickMenuState(MenuPage.MAIN, listOf(MenuItem.Resume), 0)
        assertEquals("hint", MenuLabels.note(main, "hint", null))
        val single = default.copy(actions = mapOf(HotkeyAction.QUICK_LOAD to Binding.Single(KEYCODE_BUTTON_MODE)))
        assertEquals("Home load", MenuLabels.hotkeyHint(single))
        assertNull(MenuLabels.hotkeyHint(default.copy(hotkeyButton = null, actions = emptyMap())))
    }

    @Test fun `no achievements is only said once they have loaded`() {
        val page = QuickMenuState(MenuPage.ACHIEVEMENTS, listOf(MenuItem.BackToMenu), 0)
        assertNull(MenuLabels.note(page, null, RaMenu(RaTexts.LOADING, "", emptyList())))
        assertEquals(MenuLabels.NO_ACHIEVEMENTS, MenuLabels.note(page, null, RaMenu("0 of 0", "", emptyList())))
    }

    @Test fun `RetroAchievements labels`() {
        val row = AchievementRow(1, 5, false, "Locked", "Press A", "", "", 0f, null)
        val fmt: (Long) -> String = { "t" }
        assertEquals("Achievements", MenuLabels.label(MenuItem.Achievements, fmt))
        assertEquals("Press A", MenuLabels.label(MenuItem.Achievement(row), fmt))
        assertEquals("Achievements", MenuLabels.title(MenuPage.ACHIEVEMENTS))
    }
}
