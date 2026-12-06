// Adapted from gba-duo (khumam, GPL v3).
package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.controls.HotkeyAction
import com.kirbyletsgo.snesduo.saves.StateSlots

/**
 * Carries out the one-shot hotkey actions [com.kirbyletsgo.snesduo.controls.InputMapper] hands back. Keeps the
 * current save-state slot (shared with the quick menu via [select]). Main thread only.
 */
class HotkeyActions(private val host: Host) {
    interface Host {
        fun saveState(slot: Int)

        fun loadState(slot: Int)

        fun hasState(slot: Int): Boolean

        fun notice(text: String)

        fun exit()
    }

    var slot: Int = StateSlots.SLOTS.first
        private set

    fun select(slot: Int) {
        require(slot in StateSlots.SLOTS) { "Slot $slot is not 1..9" }
        this.slot = slot
    }

    fun perform(action: HotkeyAction) {
        when (action) {
            HotkeyAction.QUICK_SAVE -> host.saveState(slot)
            HotkeyAction.QUICK_LOAD -> if (host.hasState(
                    slot
                )
            ) {
                host.loadState(slot)
            } else {
                host.notice("Slot $slot is empty")
            }
            HotkeyAction.NEXT_SLOT -> moveTo(StateSlots.next(slot))
            HotkeyAction.PREV_SLOT -> moveTo(StateSlots.previous(slot))
            HotkeyAction.EXIT -> host.exit()
            HotkeyAction.FAST_FORWARD, HotkeyAction.REWIND -> Unit // held; the InputMapper tracks them
        }
    }

    private fun moveTo(next: Int) {
        slot = next
        host.notice(if (host.hasState(next)) "Slot $next" else "Slot $next (empty)")
    }
}
