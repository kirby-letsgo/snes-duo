package com.kirbyletsgo.snesduo.player.menu

import com.kirbyletsgo.snesduo.achievements.AchievementRow
import com.kirbyletsgo.snesduo.player.AspectMode
import com.kirbyletsgo.snesduo.saves.SlotInfo
import com.kirbyletsgo.snesduo.saves.StateSlots
import org.junit.Assert.assertEquals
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

    @Test fun `RetroAchievements labels`() {
        val row = AchievementRow(1, 5, false, "Locked", "Press A", "", "", 0f, null)
        val fmt: (Long) -> String = { "t" }
        assertEquals("Achievements", MenuLabels.label(MenuItem.Achievements, fmt))
        assertEquals("Press A", MenuLabels.label(MenuItem.Achievement(row), fmt))
        assertEquals("Achievements", MenuLabels.title(MenuPage.ACHIEVEMENTS))
    }
}
