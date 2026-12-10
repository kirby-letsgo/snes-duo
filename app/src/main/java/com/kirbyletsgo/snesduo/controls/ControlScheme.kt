// Adapted from gba-duo (khumam, GPL v3).
package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent
import com.kirbyletsgo.snesduo.engine.SnesButtons

/** What a button can do besides pressing a SNES button, in the order the Controls page lists them. */
enum class HotkeyAction {
    FAST_FORWARD,
    REWIND,
    QUICK_SAVE,
    QUICK_LOAD,
    NEXT_SLOT,
    PREV_SLOT,
    EXIT;

    /** Held actions last while their button is down; the others fire once, on press. */
    val held: Boolean get() = this == FAST_FORWARD || this == REWIND
}

/** What triggers an action: its key alone, or its key while the hotkey button is held. */
sealed interface Binding {
    val keyCode: Int

    data class Single(override val keyCode: Int) : Binding

    data class WithHotkey(override val keyCode: Int) : Binding
}

/** The SNES buttons in the order the Controls page lists them. */
val GAME_BUTTONS: List<Int> = listOf(
    SnesButtons.B, SnesButtons.A, SnesButtons.Y, SnesButtons.X, SnesButtons.L, SnesButtons.R,
    SnesButtons.START, SnesButtons.SELECT, SnesButtons.UP, SnesButtons.DOWN, SnesButtons.LEFT, SnesButtons.RIGHT
)

sealed interface Target {
    data class Button(val bit: Int) : Target

    data class Action(val action: HotkeyAction) : Target
}

/** A key that changed owner as a side effect of an assignment. [keyCode] 0 means [to] was left unassigned. */
data class Moved(val keyCode: Int, val to: Target)

enum class Refusal { BACK_KEY, IS_HOTKEY_BUTTON, WOULD_LEAVE_BUTTON_EMPTY, NO_HOTKEY_BUTTON }

sealed interface Change {
    data class Done(val scheme: ControlScheme, val moved: Moved?) : Change

    data class Refused(val reason: Refusal) : Change
}

/**
 * Which built-in button does what. Immutable and pure: every edit returns a new scheme.
 *
 * One key has at most one job: a SNES button or a [Binding.Single] action. Giving a used key to something else
 * swaps the two. [Binding.WithHotkey] bindings only count while the hotkey button is held, so they may reuse any key
 * except the hotkey button. BACK is not part of the scheme: it always opens the quick menu.
 *
 * @param buttons SNES button bit ([SnesButtons]) → key code.
 * @param actions a missing action is unassigned.
 */
data class ControlScheme(val buttons: Map<Int, Int>, val hotkeyButton: Int?, val actions: Map<HotkeyAction, Binding>) {
    fun gameBitFor(keyCode: Int): Int? = buttons.entries.firstOrNull { it.value == keyCode }?.key

    fun singleActionFor(keyCode: Int): HotkeyAction? =
        actions.entries.firstOrNull { (it.value as? Binding.Single)?.keyCode == keyCode }?.key

    fun hotkeyActionFor(keyCode: Int): HotkeyAction? =
        actions.entries.firstOrNull { (it.value as? Binding.WithHotkey)?.keyCode == keyCode }?.key

    fun assignButton(bit: Int, keyCode: Int): Change {
        if (keyCode == KeyEvent.KEYCODE_BACK) return Change.Refused(Refusal.BACK_KEY)
        val previous = buttons.getValue(bit)
        val otherBit = gameBitFor(keyCode)
        val action = singleActionFor(keyCode)
        return when {
            previous == keyCode -> Change.Done(this, null)
            otherBit != null -> Change.Done(
                copy(buttons = buttons + (bit to keyCode) + (otherBit to previous)),
                Moved(previous, Target.Button(otherBit))
            )
            // The action would get the button's old key; if that is the hotkey button it can't be a Single binding.
            action != null && previous == hotkeyButton -> Change.Done(
                copy(buttons = buttons + (bit to keyCode), actions = actions - action),
                Moved(0, Target.Action(action))
            )
            action != null -> Change.Done(
                copy(buttons = buttons + (bit to keyCode), actions = actions + (action to Binding.Single(previous))),
                Moved(previous, Target.Action(action))
            )
            else -> Change.Done(copy(buttons = buttons + (bit to keyCode)), null)
        }
    }

    /** [binding] null unassigns [action]. */
    fun assignAction(action: HotkeyAction, binding: Binding?): Change = when {
        binding == null -> Change.Done(copy(actions = actions - action), null)
        binding.keyCode == KeyEvent.KEYCODE_BACK -> Change.Refused(Refusal.BACK_KEY)
        binding.keyCode == hotkeyButton -> Change.Refused(Refusal.IS_HOTKEY_BUTTON)
        binding is Binding.WithHotkey && hotkeyButton == null -> Change.Refused(Refusal.NO_HOTKEY_BUTTON)
        actions[action] == binding -> Change.Done(this, null)
        binding is Binding.Single && gameBitFor(binding.keyCode) != null -> takeFromButton(action, binding)
        else -> takeFromAction(action, binding)
    }

    /** A Single action takes a SNES button's key; the button gets the action's old key, if it had one. */
    private fun takeFromButton(action: HotkeyAction, binding: Binding.Single): Change {
        val bit = gameBitFor(binding.keyCode) ?: return Change.Done(copy(actions = actions + (action to binding)), null)
        val give = (actions[action] as? Binding.Single)?.keyCode
            ?: return Change.Refused(Refusal.WOULD_LEAVE_BUTTON_EMPTY)
        return Change.Done(
            copy(buttons = buttons + (bit to give), actions = actions + (action to binding)),
            Moved(give, Target.Button(bit))
        )
    }

    /** An action takes a key another action of the same kind uses; that one gets this action's old binding, if any. */
    private fun takeFromAction(action: HotkeyAction, binding: Binding): Change {
        val other = if (binding is Binding.Single) {
            singleActionFor(binding.keyCode)
        } else {
            hotkeyActionFor(binding.keyCode)
        }
        if (other == null || other == action) return Change.Done(copy(actions = actions + (action to binding)), null)
        val give = actions[action]?.takeIf { it::class == binding::class }
        val next = (actions + (action to binding)).let { if (give != null) it + (other to give) else it - other }
        return Change.Done(copy(actions = next), Moved(give?.keyCode ?: 0, Target.Action(other)))
    }

    /** Actions that [setHotkeyButton] with [keyCode] would unassign, so the page can say so. */
    fun actionsUnassignedBy(keyCode: Int): List<HotkeyAction> =
        HotkeyAction.entries.filter { actions[it]?.keyCode == keyCode }

    /** [keyCode] null means no hotkey button, which also drops every combo (they'd have nothing to hold). */
    fun setHotkeyButton(keyCode: Int?): Change {
        if (keyCode == KeyEvent.KEYCODE_BACK) return Change.Refused(Refusal.BACK_KEY)
        val kept = actions.filterValues { b ->
            if (keyCode == null) b !is Binding.WithHotkey else b.keyCode != keyCode
        }
        return Change.Done(copy(hotkeyButton = keyCode, actions = kept), null)
    }

    /** Default SNES buttons. A Single action on a key a default button now uses becomes unassigned. */
    fun withDefaultButtons(): ControlScheme {
        val keys = DEFAULT.buttons.values.toSet()
        return copy(
            buttons = DEFAULT.buttons,
            actions = actions.filterValues { !(it is Binding.Single && it.keyCode in keys) }
        )
    }

    /** Default hotkey button (Select) and actions. A default on a key a SNES button uses stays unassigned. */
    fun withDefaultHotkeys(): ControlScheme {
        val used = buttons.values.toSet()
        return copy(
            hotkeyButton = DEFAULT.hotkeyButton,
            actions = DEFAULT.actions.filterValues { !(it is Binding.Single && it.keyCode in used) }
        )
    }

    companion object {
        /**
         * Defaults: Select is the hotkey button (a Select press on its own still reaches the game, see InputMapper);
         * Select + R1 / L1 quick save / load, Select + Left / Right change slot, R2 / L2 hold fast-forward / rewind.
         * Only a scheme nobody stored gets these: a stored one keeps its own hotkeys ([ControlSchemeCodec]).
         */
        val DEFAULT = ControlScheme(
            buttons = mapOf(
                SnesButtons.B to KeyEvent.KEYCODE_BUTTON_A,
                SnesButtons.A to KeyEvent.KEYCODE_BUTTON_B,
                SnesButtons.Y to KeyEvent.KEYCODE_BUTTON_X,
                SnesButtons.X to KeyEvent.KEYCODE_BUTTON_Y,
                SnesButtons.L to KeyEvent.KEYCODE_BUTTON_L1,
                SnesButtons.R to KeyEvent.KEYCODE_BUTTON_R1,
                SnesButtons.START to KeyEvent.KEYCODE_BUTTON_START,
                SnesButtons.SELECT to KeyEvent.KEYCODE_BUTTON_SELECT,
                SnesButtons.UP to KeyEvent.KEYCODE_DPAD_UP,
                SnesButtons.DOWN to KeyEvent.KEYCODE_DPAD_DOWN,
                SnesButtons.LEFT to KeyEvent.KEYCODE_DPAD_LEFT,
                SnesButtons.RIGHT to KeyEvent.KEYCODE_DPAD_RIGHT
            ),
            hotkeyButton = KeyEvent.KEYCODE_BUTTON_SELECT,
            actions = mapOf(
                HotkeyAction.FAST_FORWARD to Binding.Single(KeyEvent.KEYCODE_BUTTON_R2),
                HotkeyAction.REWIND to Binding.Single(KeyEvent.KEYCODE_BUTTON_L2),
                HotkeyAction.QUICK_SAVE to Binding.WithHotkey(KeyEvent.KEYCODE_BUTTON_R1),
                HotkeyAction.QUICK_LOAD to Binding.WithHotkey(KeyEvent.KEYCODE_BUTTON_L1),
                HotkeyAction.NEXT_SLOT to Binding.WithHotkey(KeyEvent.KEYCODE_DPAD_RIGHT),
                HotkeyAction.PREV_SLOT to Binding.WithHotkey(KeyEvent.KEYCODE_DPAD_LEFT)
            )
        )
    }
}
