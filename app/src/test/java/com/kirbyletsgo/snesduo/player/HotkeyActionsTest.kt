package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.controls.HotkeyAction
import com.kirbyletsgo.snesduo.saves.StateSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HotkeyActionsTest {
    private class FakeHost(val filled: Set<Int> = emptySet()) : HotkeyActions.Host {
        val calls = mutableListOf<String>()

        override fun saveState(slot: Int) {
            calls += "save $slot"
        }

        override fun loadState(slot: Int) {
            calls += "load $slot"
        }

        override fun hasState(slot: Int) = slot in filled

        override fun notice(text: String) {
            calls += "notice $text"
        }

        override fun exit() {
            calls += "exit"
        }
    }

    @Test fun `quick save and load use the current slot`() {
        val host = FakeHost(filled = setOf(1))
        val actions = HotkeyActions(host)
        actions.perform(HotkeyAction.QUICK_SAVE)
        actions.perform(HotkeyAction.QUICK_LOAD)
        assertEquals(listOf("save 1", "load 1"), host.calls)
    }

    @Test fun `quick load of an empty slot only tells the player`() {
        val host = FakeHost()
        HotkeyActions(host).perform(HotkeyAction.QUICK_LOAD)
        assertEquals(listOf("notice Slot 1 is empty"), host.calls)
    }

    @Test fun `slot cycling wraps and says whether the slot is empty`() {
        val host = FakeHost(filled = setOf(9))
        val actions = HotkeyActions(host)
        actions.perform(HotkeyAction.PREV_SLOT)
        actions.perform(HotkeyAction.NEXT_SLOT)
        assertEquals(1, actions.slot)
        assertEquals(listOf("notice Slot 9", "notice Slot 1 (empty)"), host.calls)
    }

    @Test fun `select sets the slot quick save uses`() {
        val host = FakeHost()
        val actions = HotkeyActions(host)
        actions.select(5)
        actions.perform(HotkeyAction.QUICK_SAVE)
        assertEquals(listOf("save 5"), host.calls)
    }

    @Test fun `exit and held actions`() {
        val host = FakeHost()
        val actions = HotkeyActions(host)
        actions.perform(HotkeyAction.FAST_FORWARD)
        actions.perform(HotkeyAction.REWIND)
        actions.perform(HotkeyAction.EXIT)
        assertEquals(listOf("exit"), host.calls)
    }

    @Test fun `hotkeys never reach the safety states`() {
        listOf(StateSlots.SAFETY, StateSlots.SAFETY_PREVIOUS).forEach { slot ->
            assertThrows(IllegalArgumentException::class.java) { HotkeyActions(FakeHost()).select(slot) }
        }
        val host = FakeHost(filled = setOf(StateSlots.SAFETY, StateSlots.SAFETY_PREVIOUS))
        val hotkeys = HotkeyActions(host)
        repeat(20) { hotkeys.perform(HotkeyAction.PREV_SLOT) }
        repeat(20) { hotkeys.perform(HotkeyAction.NEXT_SLOT) }
        assertTrue(hotkeys.slot in StateSlots.SLOTS)
    }
}
