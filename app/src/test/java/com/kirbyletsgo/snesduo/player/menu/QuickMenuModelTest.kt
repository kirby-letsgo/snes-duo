package com.kirbyletsgo.snesduo.player.menu

import android.view.KeyEvent.KEYCODE_BACK
import android.view.KeyEvent.KEYCODE_BUTTON_A
import android.view.KeyEvent.KEYCODE_BUTTON_B
import android.view.KeyEvent.KEYCODE_DPAD_CENTER
import android.view.KeyEvent.KEYCODE_DPAD_DOWN
import android.view.KeyEvent.KEYCODE_DPAD_UP
import android.view.KeyEvent.KEYCODE_VOLUME_UP
import com.kirbyletsgo.snesduo.achievements.AchievementRow
import com.kirbyletsgo.snesduo.player.AspectMode
import com.kirbyletsgo.snesduo.saves.SlotInfo
import com.kirbyletsgo.snesduo.saves.StateSlots
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickMenuModelTest {
    private val slots = (1..9).map { SlotInfo(it, if (it == 2) 1_000L else null) }
    private val values = MenuValues(ffSpeed = 2, aspect = AspectMode.FOUR_THREE, integerScale = false, slots = slots)
    private val model = QuickMenuModel(values)

    private fun selectItem(item: MenuItem): MenuEffect = model.select(model.state.items.indexOf(item))

    @Test fun `main page lists the spec's items, Resume selected`() {
        assertEquals(MenuPage.MAIN, model.state.page)
        assertEquals(
            listOf(
                MenuItem.Resume,
                MenuItem.SaveState,
                MenuItem.LoadState,
                MenuItem.FastForward(2),
                MenuItem.Aspect(AspectMode.FOUR_THREE),
                MenuItem.IntegerScale(false),
                MenuItem.Reset,
                MenuItem.Quit
            ),
            model.state.items
        )
        assertEquals(0, model.state.selected)
    }

    @Test fun `up and down wrap`() {
        model.onKey(KEYCODE_DPAD_UP)
        assertEquals(7, model.state.selected)
        model.onKey(KEYCODE_DPAD_DOWN)
        model.onKey(KEYCODE_DPAD_DOWN)
        assertEquals(1, model.state.selected)
    }

    @Test fun `confirm keys activate the selection`() {
        assertEquals(MenuEffect.Close, model.onKey(KEYCODE_BUTTON_A))
        assertEquals(MenuEffect.Close, QuickMenuModel(values).onKey(KEYCODE_DPAD_CENTER))
    }

    @Test fun `back on the main page closes the menu`() {
        assertEquals(MenuEffect.Close, model.onKey(KEYCODE_BACK))
        assertEquals(MenuEffect.Close, QuickMenuModel(values).onKey(KEYCODE_BUTTON_B))
    }

    @Test fun `other keys do nothing`() {
        assertEquals(MenuEffect.None, model.onKey(KEYCODE_VOLUME_UP))
    }

    @Test fun `save state opens nine slots and saves to the chosen one`() {
        assertEquals(MenuEffect.None, selectItem(MenuItem.SaveState))
        assertEquals(MenuPage.SAVE, model.state.page)
        assertEquals(9, model.state.items.size)
        assertEquals(MenuEffect.SaveState(3), model.select(2))
    }

    @Test fun `load state ignores empty slots`() {
        selectItem(MenuItem.LoadState)
        assertEquals(MenuEffect.None, model.select(0))
        assertEquals(MenuEffect.LoadState(2), model.select(1))
    }

    @Test fun `back from a slot page returns to its item on the main page`() {
        selectItem(MenuItem.LoadState)
        assertEquals(MenuEffect.None, model.onKey(KEYCODE_BACK))
        assertEquals(MenuPage.MAIN, model.state.page)
        assertEquals(MenuItem.LoadState, model.state.items[model.state.selected])
    }

    @Test fun `setting items report their effect and show new values`() {
        assertEquals(MenuEffect.CycleFastForward, selectItem(MenuItem.FastForward(2)))
        assertEquals(MenuEffect.CycleAspect, selectItem(MenuItem.Aspect(AspectMode.FOUR_THREE)))
        assertEquals(MenuEffect.ToggleIntegerScale, selectItem(MenuItem.IntegerScale(false)))
        val selected = model.state.selected
        model.values = values.copy(ffSpeed = 3, integerScale = true)
        assertEquals(MenuItem.FastForward(3), model.state.items[3])
        assertEquals(MenuItem.IntegerScale(true), model.state.items[5])
        assertEquals(selected, model.state.selected)
    }

    @Test fun `reset asks first`() {
        assertEquals(MenuEffect.None, selectItem(MenuItem.Reset))
        assertEquals(MenuPage.RESET, model.state.page)
        assertEquals(listOf(MenuItem.ConfirmReset, MenuItem.Back), model.state.items)
        assertEquals(MenuEffect.Reset, model.select(0))
    }

    @Test fun `cancelling reset goes back to main`() {
        selectItem(MenuItem.Reset)
        assertEquals(MenuEffect.None, model.select(1))
        assertEquals(MenuPage.MAIN, model.state.page)
        assertEquals(MenuItem.Reset, model.state.items[model.state.selected])
    }

    @Test fun `quit asks first, starting on Cancel`() {
        assertEquals(MenuEffect.None, selectItem(MenuItem.Quit))
        assertEquals(MenuPage.QUIT, model.state.page)
        assertEquals(listOf(MenuItem.ConfirmQuit, MenuItem.Back), model.state.items)
        assertEquals(MenuItem.Back, model.state.items[model.state.selected])
        assertEquals(MenuEffect.Quit, model.select(0))
    }

    @Test fun `cancelling quit goes back to its item`() {
        selectItem(MenuItem.Quit)
        assertEquals(MenuEffect.None, model.onKey(KEYCODE_BUTTON_A)) // A on Cancel
        assertEquals(MenuPage.MAIN, model.state.page)
        assertEquals(MenuItem.Quit, model.state.items[model.state.selected])
    }

    @Test fun `the exit hotkey opens the quit confirm directly`() {
        model.confirmQuit()
        assertEquals(MenuPage.QUIT, model.state.page)
        assertEquals(MenuItem.Back, model.state.items[model.state.selected])
        assertEquals(MenuEffect.None, model.onKey(KEYCODE_BUTTON_B))
        assertEquals(MenuPage.MAIN, model.state.page)
    }

    @Test fun `choosing an empty slot to load says so until the selection moves`() {
        selectItem(MenuItem.LoadState)
        assertEquals(MenuEffect.None, model.select(0))
        assertEquals(1, model.state.emptySlot)
        assertEquals("Slot 1 is empty", MenuLabels.note(model.state, null, null))
        model.onKey(KEYCODE_DPAD_DOWN)
        assertEquals(null, model.state.emptySlot)
        assertEquals(null, MenuLabels.note(model.state, null, null))
    }

    @Test fun `out of range taps are ignored`() {
        assertEquals(MenuEffect.None, model.select(42))
    }

    @Test fun `reset confirm starts on Cancel`() {
        selectItem(MenuItem.Reset)
        assertEquals(MenuItem.Back, model.state.items[model.state.selected])
        assertEquals(MenuEffect.None, model.onKey(KEYCODE_BUTTON_A)) // confirms Cancel: back to main
        assertEquals(MenuPage.MAIN, model.state.page)
    }

    @Test fun `saving over an occupied slot asks first, starting on Cancel`() {
        selectItem(MenuItem.SaveState)
        assertEquals(MenuEffect.None, model.select(1)) // slot 2 is occupied
        assertEquals(MenuPage.OVERWRITE, model.state.page)
        assertEquals(listOf(MenuItem.ConfirmOverwrite(2), MenuItem.Back), model.state.items)
        assertEquals(MenuItem.Back, model.state.items[model.state.selected])
        assertEquals(MenuEffect.None, model.onKey(KEYCODE_BACK))
        assertEquals(MenuPage.SAVE, model.state.page)
        assertEquals(1, model.state.selected)
        model.select(1)
        assertEquals(MenuEffect.SaveState(2), model.select(0))
        assertEquals(MenuPage.SAVE, model.state.page)
    }

    @Test fun `repeats scroll but never activate or go back`() {
        assertEquals(MenuEffect.None, model.onKey(KEYCODE_DPAD_DOWN, repeatCount = 1))
        assertEquals(1, model.state.selected)
        assertEquals(MenuEffect.None, model.onKey(KEYCODE_BUTTON_A, repeatCount = 1))
        assertEquals(MenuEffect.None, model.onKey(KEYCODE_BACK, repeatCount = 1))
        assertEquals(MenuPage.MAIN, model.state.page)
    }

    @Test fun `saved safety states are offered for loading only, after the slots`() {
        val safety = SlotInfo(StateSlots.SAFETY, 5L)
        val previous = SlotInfo(StateSlots.SAFETY_PREVIOUS, 4L)
        val withSafety = QuickMenuModel(
            values.copy(safety = listOf(safety, previous, SlotInfo(StateSlots.SAFETY_PREVIOUS, null)))
        )
        withSafety.select(withSafety.state.items.indexOf(MenuItem.LoadState))
        assertEquals(
            slots.map { MenuItem.Slot(it) } + MenuItem.Slot(safety) + MenuItem.Slot(previous),
            withSafety.state.items
        )
        assertEquals(
            MenuEffect.LoadState(StateSlots.SAFETY_PREVIOUS),
            withSafety.select(withSafety.state.items.lastIndex)
        )
        withSafety.onKey(KEYCODE_BACK)
        withSafety.select(withSafety.state.items.indexOf(MenuItem.SaveState))
        assertEquals(slots.map { MenuItem.Slot(it) }, withSafety.state.items)
    }

    private val row = AchievementRow(5501, 5, false, "Locked", "Press A", "Hold A", "", 0f, null)

    private fun raValues(rows: List<AchievementRow> = listOf(row)) =
        values.copy(ra = RaMenu("0 of 1 unlocked · 0 of 5 points", "Testing", rows))

    @Test fun `with achievements the main page adds Achievements, and nothing else changes`() {
        val m = QuickMenuModel(raValues())
        assertEquals(
            listOf(
                MenuItem.Resume,
                MenuItem.SaveState,
                MenuItem.LoadState,
                MenuItem.Achievements,
                MenuItem.FastForward(2),
                MenuItem.Aspect(AspectMode.FOUR_THREE),
                MenuItem.IntegerScale(false),
                MenuItem.Reset,
                MenuItem.Quit
            ),
            m.state.items
        )
    }

    @Test fun `the achievements page lists the rows and B goes back to its item`() {
        val m = QuickMenuModel(raValues())
        m.select(m.state.items.indexOf(MenuItem.Achievements))
        assertEquals(MenuPage.ACHIEVEMENTS, m.state.page)
        assertEquals(listOf(MenuItem.Achievement(row)), m.state.items)
        assertEquals(MenuEffect.None, m.select(0))
        m.onKey(KEYCODE_BUTTON_B)
        assertEquals(MenuPage.MAIN, m.state.page)
        assertEquals(MenuItem.Achievements, m.state.items[m.state.selected])
    }

    @Test fun `an empty achievement list says so and shows Back`() {
        val values = raValues(rows = emptyList())
        val m = QuickMenuModel(values)
        m.select(m.state.items.indexOf(MenuItem.Achievements))
        assertEquals(listOf(MenuItem.BackToMenu), m.state.items)
        assertEquals("Back", MenuLabels.label(MenuItem.BackToMenu) { "" })
        assertEquals(MenuLabels.NO_ACHIEVEMENTS, MenuLabels.note(m.state, null, values.ra))
        m.select(0)
        assertEquals(MenuPage.MAIN, m.state.page)
    }

    @Test fun `new values keep the selected item`() {
        val m = QuickMenuModel(values)
        repeat(3) { m.onKey(KEYCODE_DPAD_DOWN) }
        assertEquals(MenuItem.FastForward(2), m.state.items[m.state.selected])
        m.values = raValues() // Achievements is inserted above it
        assertEquals(MenuItem.FastForward(2), m.state.items[m.state.selected])
    }
}
