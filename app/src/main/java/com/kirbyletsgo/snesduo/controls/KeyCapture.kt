// Adapted from gba-duo (khumam, GPL v3).
package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent

/**
 * "Press a button…" as a state machine, fed the key events and clock ticks of the Controls page. Pure. The capture
 * finishes when the first key (or, for "hotkey + button", the combo key) is released; other keys pressed meanwhile are
 * ignored, so pressing two buttons at once assigns the first one. BACK, or any key held for [cancelAfterMs], cancels
 * instead, so BACK and long holds can never be assigned.
 *
 * @param hotkeyButton the hotkey button, to recognise "hotkey + button".
 * @param allowCombo true for action rows; SNES-button and hotkey-button rows always capture a single key.
 */
class KeyCapture(
    private val hotkeyButton: Int?,
    private val allowCombo: Boolean,
    private val cancelAfterMs: Long = 2000
) {
    sealed interface Outcome {
        data object Waiting : Outcome

        data object Cancelled : Outcome

        data class Captured(val binding: Binding) : Outcome
    }

    private var first: Int? = null
    private var combo: Int? = null
    private var hotkeyHeld = false
    private var firstDownAt = 0L

    /** Key repeats ([repeatCount] > 0) are ignored: only the real press and release count. */
    fun onKey(keyCode: Int, down: Boolean, timeMs: Long, repeatCount: Int = 0): Outcome = when {
        repeatCount > 0 -> Outcome.Waiting
        keyCode == KeyEvent.KEYCODE_BACK -> if (down) Outcome.Cancelled else Outcome.Waiting
        down -> {
            onDown(keyCode, timeMs)
            Outcome.Waiting
        }
        else -> onUp(keyCode, timeMs)
    }

    private fun onUp(keyCode: Int, timeMs: Long): Outcome {
        val start = first ?: return Outcome.Waiting
        val other = combo
        // Only the key that decides the binding ends the capture; releasing the hotkey button first just waits.
        val deciding = other ?: start
        if (keyCode != deciding) return Outcome.Waiting
        if (timeMs - firstDownAt >= cancelAfterMs) return Outcome.Cancelled
        return Outcome.Captured(if (other != null) Binding.WithHotkey(other) else Binding.Single(start))
    }

    fun onTick(timeMs: Long): Outcome =
        if (first != null && timeMs - firstDownAt >= cancelAfterMs) Outcome.Cancelled else Outcome.Waiting

    private fun onDown(keyCode: Int, timeMs: Long) {
        if (first == null) {
            first = keyCode
            firstDownAt = timeMs
        }
        if (!allowCombo || hotkeyButton == null || first != hotkeyButton) return
        if (keyCode == hotkeyButton) {
            hotkeyHeld = true
        } else if (hotkeyHeld && combo == null) {
            combo = keyCode
        }
    }
}
