// Adapted from gba-duo (khumam, GPL v3).
package com.kirbyletsgo.snesduo.controls

import android.view.KeyEvent

/**
 * "Press a button…" as a state machine, fed the key events and clock ticks of the Controls page. Pure. The capture
 * finishes on the first key release. BACK, or any key held for [cancelAfterMs], cancels instead, so BACK and long
 * holds can never be assigned.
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
        else -> onUp(timeMs)
    }

    private fun onUp(timeMs: Long): Outcome {
        val start = first ?: return Outcome.Waiting
        if (timeMs - firstDownAt >= cancelAfterMs) return Outcome.Cancelled
        val other = combo
        return Outcome.Captured(if (other != null) Binding.WithHotkey(other) else Binding.Single(start))
    }

    fun onTick(timeMs: Long): Outcome =
        if (first != null && timeMs - firstDownAt >= cancelAfterMs) Outcome.Cancelled else Outcome.Waiting

    private fun onDown(keyCode: Int, timeMs: Long) {
        if (first == null) {
            first = keyCode
            firstDownAt = timeMs
        }
        if (!allowCombo || hotkeyButton == null) return
        if (keyCode == hotkeyButton) {
            hotkeyHeld = true
        } else if (hotkeyHeld && combo == null) {
            combo = keyCode
        }
    }
}
