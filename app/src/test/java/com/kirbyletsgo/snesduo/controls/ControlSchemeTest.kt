package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent.KEYCODE_BACK
import android.view.KeyEvent.KEYCODE_BUTTON_A
import android.view.KeyEvent.KEYCODE_BUTTON_B
import android.view.KeyEvent.KEYCODE_BUTTON_L1
import android.view.KeyEvent.KEYCODE_BUTTON_L2
import android.view.KeyEvent.KEYCODE_BUTTON_MODE
import android.view.KeyEvent.KEYCODE_BUTTON_R1
import android.view.KeyEvent.KEYCODE_BUTTON_R2
import android.view.KeyEvent.KEYCODE_BUTTON_SELECT
import android.view.KeyEvent.KEYCODE_BUTTON_THUMBL
import android.view.KeyEvent.KEYCODE_BUTTON_X
import android.view.KeyEvent.KEYCODE_BUTTON_Y
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import com.kirbyletsgo.snesduo.engine.SnesButtons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ControlSchemeTest {
    private val default = ControlScheme.DEFAULT

    private fun Change.done(): Change.Done = this as Change.Done

    @Test fun `default maps the SNES layout by position`() {
        assertEquals(SnesButtons.B, default.gameBitFor(KEYCODE_BUTTON_A))
        assertEquals(SnesButtons.A, default.gameBitFor(KEYCODE_BUTTON_B))
        assertEquals(SnesButtons.Y, default.gameBitFor(KEYCODE_BUTTON_X))
        assertEquals(SnesButtons.X, default.gameBitFor(KEYCODE_BUTTON_Y))
        assertEquals(HotkeyAction.FAST_FORWARD, default.singleActionFor(KEYCODE_BUTTON_R2))
        assertEquals(HotkeyAction.REWIND, default.singleActionFor(KEYCODE_BUTTON_L2))
        assertEquals(GAME_BUTTONS.toSet(), default.buttons.keys)
    }

    @Test fun `default hotkeys are Select plus R1 and L1 to save and load, Left and Right to change slot`() {
        assertEquals(KEYCODE_BUTTON_SELECT, default.hotkeyButton)
        assertEquals(HotkeyAction.QUICK_SAVE, default.hotkeyActionFor(KEYCODE_BUTTON_R1))
        assertEquals(HotkeyAction.QUICK_LOAD, default.hotkeyActionFor(KEYCODE_BUTTON_L1))
        assertEquals(HotkeyAction.PREV_SLOT, default.hotkeyActionFor(KEYCODE_DPAD_LEFT))
        assertEquals(HotkeyAction.NEXT_SLOT, default.hotkeyActionFor(KEYCODE_DPAD_RIGHT))
        assertNull(default.actions[HotkeyAction.EXIT])
        // Select is still the SNES Select button (a press without a combo reaches the game as a tap).
        assertEquals(SnesButtons.SELECT, default.gameBitFor(KEYCODE_BUTTON_SELECT))
    }

    @Test fun `assigning a button another button uses swaps them`() {
        val done = default.assignButton(SnesButtons.B, KEYCODE_BUTTON_B).done()
        assertEquals(KEYCODE_BUTTON_B, done.scheme.buttons[SnesButtons.B])
        assertEquals(KEYCODE_BUTTON_A, done.scheme.buttons[SnesButtons.A])
        assertEquals(Moved(KEYCODE_BUTTON_A, Target.Button(SnesButtons.A)), done.moved)
    }

    @Test fun `assigning a button an action's key gives the action the button's old key`() {
        val done = default.assignButton(SnesButtons.B, KEYCODE_BUTTON_R2).done()
        assertEquals(KEYCODE_BUTTON_R2, done.scheme.buttons[SnesButtons.B])
        assertEquals(Binding.Single(KEYCODE_BUTTON_A), done.scheme.actions[HotkeyAction.FAST_FORWARD])
        assertEquals(Moved(KEYCODE_BUTTON_A, Target.Action(HotkeyAction.FAST_FORWARD)), done.moved)
    }

    @Test fun `assigning a free key just moves the button`() {
        val done = default.assignButton(SnesButtons.SELECT, KEYCODE_BUTTON_THUMBL).done()
        assertEquals(KEYCODE_BUTTON_THUMBL, done.scheme.buttons[SnesButtons.SELECT])
        assertNull(done.moved)
    }

    @Test fun `back can never be assigned`() {
        assertEquals(Change.Refused(Refusal.BACK_KEY), default.assignButton(SnesButtons.B, KEYCODE_BACK))
        assertEquals(
            Change.Refused(Refusal.BACK_KEY),
            default.assignAction(HotkeyAction.QUICK_SAVE, Binding.Single(KEYCODE_BACK))
        )
        assertEquals(Change.Refused(Refusal.BACK_KEY), default.setHotkeyButton(KEYCODE_BACK))
    }

    @Test fun `an action on a free key`() {
        val done = default.assignAction(HotkeyAction.QUICK_SAVE, Binding.Single(KEYCODE_BUTTON_MODE)).done()
        assertEquals(HotkeyAction.QUICK_SAVE, done.scheme.singleActionFor(KEYCODE_BUTTON_MODE))
        assertNull(done.moved)
    }

    @Test fun `an action on a game button's key swaps with the action's old key`() {
        val done = default.assignAction(HotkeyAction.FAST_FORWARD, Binding.Single(KEYCODE_BUTTON_A)).done()
        assertEquals(Binding.Single(KEYCODE_BUTTON_A), done.scheme.actions[HotkeyAction.FAST_FORWARD])
        assertEquals(KEYCODE_BUTTON_R2, done.scheme.buttons[SnesButtons.B])
        assertEquals(Moved(KEYCODE_BUTTON_R2, Target.Button(SnesButtons.B)), done.moved)
    }

    @Test fun `an unassigned action can't take a game button's key`() {
        assertEquals(
            Change.Refused(Refusal.WOULD_LEAVE_BUTTON_EMPTY),
            default.assignAction(HotkeyAction.QUICK_SAVE, Binding.Single(KEYCODE_BUTTON_A))
        )
    }

    @Test fun `an action on another action's key swaps them`() {
        val done = default.assignAction(HotkeyAction.FAST_FORWARD, Binding.Single(KEYCODE_BUTTON_L2)).done()
        assertEquals(Binding.Single(KEYCODE_BUTTON_L2), done.scheme.actions[HotkeyAction.FAST_FORWARD])
        assertEquals(Binding.Single(KEYCODE_BUTTON_R2), done.scheme.actions[HotkeyAction.REWIND])
        assertEquals(Moved(KEYCODE_BUTTON_R2, Target.Action(HotkeyAction.REWIND)), done.moved)
    }

    @Test fun `taking a key from an action that gets nothing back unassigns it`() {
        val done = default.assignAction(HotkeyAction.QUICK_SAVE, Binding.Single(KEYCODE_BUTTON_R2)).done()
        assertEquals(Binding.Single(KEYCODE_BUTTON_R2), done.scheme.actions[HotkeyAction.QUICK_SAVE])
        assertNull(done.scheme.actions[HotkeyAction.FAST_FORWARD])
        assertEquals(Moved(0, Target.Action(HotkeyAction.FAST_FORWARD)), done.moved)
    }

    @Test fun `combos may reuse game-button keys but not the hotkey button`() {
        val withHotkey = default.setHotkeyButton(KEYCODE_BUTTON_SELECT).done().scheme
        val done = withHotkey.assignAction(HotkeyAction.QUICK_SAVE, Binding.WithHotkey(KEYCODE_BUTTON_R1)).done()
        assertEquals(HotkeyAction.QUICK_SAVE, done.scheme.hotkeyActionFor(KEYCODE_BUTTON_R1))
        assertEquals(SnesButtons.R, done.scheme.gameBitFor(KEYCODE_BUTTON_R1))
        assertEquals(
            Change.Refused(Refusal.IS_HOTKEY_BUTTON),
            withHotkey.assignAction(HotkeyAction.EXIT, Binding.WithHotkey(KEYCODE_BUTTON_SELECT))
        )
    }

    @Test fun `combos on the same key swap`() {
        val scheme = default.setHotkeyButton(KEYCODE_BUTTON_SELECT).done().scheme
            .assignAction(HotkeyAction.QUICK_SAVE, Binding.WithHotkey(KEYCODE_BUTTON_R1)).done().scheme
            .assignAction(HotkeyAction.QUICK_LOAD, Binding.WithHotkey(KEYCODE_BUTTON_X)).done().scheme
        val done = scheme.assignAction(HotkeyAction.QUICK_LOAD, Binding.WithHotkey(KEYCODE_BUTTON_R1)).done()
        assertEquals(HotkeyAction.QUICK_LOAD, done.scheme.hotkeyActionFor(KEYCODE_BUTTON_R1))
        assertEquals(HotkeyAction.QUICK_SAVE, done.scheme.hotkeyActionFor(KEYCODE_BUTTON_X))
    }

    @Test fun `setting the hotkey button drops actions on that key, clearing it drops all combos`() {
        val scheme = default.setHotkeyButton(KEYCODE_BUTTON_SELECT).done().scheme
            .assignAction(HotkeyAction.QUICK_SAVE, Binding.WithHotkey(KEYCODE_BUTTON_R1)).done().scheme
        assertEquals(listOf(HotkeyAction.FAST_FORWARD), scheme.actionsUnassignedBy(KEYCODE_BUTTON_R2))
        val onR2 = scheme.setHotkeyButton(KEYCODE_BUTTON_R2).done().scheme
        assertNull(onR2.actions[HotkeyAction.FAST_FORWARD])
        assertEquals(Binding.WithHotkey(KEYCODE_BUTTON_R1), onR2.actions[HotkeyAction.QUICK_SAVE])
        val cleared = onR2.setHotkeyButton(null).done().scheme
        assertNull(cleared.hotkeyButton)
        assertNull(cleared.actions[HotkeyAction.QUICK_SAVE])
    }

    @Test fun `unassigning an action`() {
        assertNull(default.assignAction(HotkeyAction.REWIND, null).done().scheme.actions[HotkeyAction.REWIND])
    }

    @Test fun `reset buttons keeps actions that don't clash`() {
        val custom = default.assignButton(SnesButtons.B, KEYCODE_BUTTON_THUMBL).done().scheme
            .assignAction(HotkeyAction.QUICK_SAVE, Binding.Single(KEYCODE_BUTTON_A)).done().scheme
        val reset = custom.withDefaultButtons()
        assertEquals(default.buttons, reset.buttons)
        assertNull(reset.actions[HotkeyAction.QUICK_SAVE]) // its key is a game button again
        assertEquals(Binding.Single(KEYCODE_BUTTON_R2), reset.actions[HotkeyAction.FAST_FORWARD])
    }

    @Test fun `reset hotkeys restores defaults that don't clash`() {
        val custom = default.assignButton(SnesButtons.SELECT, KEYCODE_BUTTON_R2).done().scheme
            .setHotkeyButton(KEYCODE_BUTTON_MODE).done().scheme
        val reset = custom.withDefaultHotkeys()
        assertEquals(KEYCODE_BUTTON_SELECT, reset.hotkeyButton)
        assertEquals(Binding.WithHotkey(KEYCODE_BUTTON_R1), reset.actions[HotkeyAction.QUICK_SAVE])
        assertNull(reset.actions[HotkeyAction.FAST_FORWARD]) // R2 is a game button now
        assertEquals(Binding.Single(KEYCODE_BUTTON_L2), reset.actions[HotkeyAction.REWIND])
    }

    @Test fun `a game button leaving the hotkey key doesn't hand it to an action as a single key`() {
        val scheme = default.setHotkeyButton(KEYCODE_BUTTON_SELECT).done().scheme
        val done = scheme.assignButton(SnesButtons.SELECT, KEYCODE_BUTTON_R2).done()
        assertEquals(KEYCODE_BUTTON_R2, done.scheme.buttons[SnesButtons.SELECT])
        assertNull(done.scheme.actions[HotkeyAction.FAST_FORWARD])
        assertEquals(Moved(0, Target.Action(HotkeyAction.FAST_FORWARD)), done.moved)
        assertEquals(KEYCODE_BUTTON_SELECT, done.scheme.hotkeyButton)
    }

    @Test fun `a combo needs a hotkey button`() {
        assertEquals(
            Change.Refused(Refusal.NO_HOTKEY_BUTTON),
            default.setHotkeyButton(null).done().scheme
                .assignAction(HotkeyAction.QUICK_SAVE, Binding.WithHotkey(KEYCODE_BUTTON_R1))
        )
    }
}
