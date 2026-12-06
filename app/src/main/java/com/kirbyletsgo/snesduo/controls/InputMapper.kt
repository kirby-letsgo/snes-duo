// Adapted from gba-duo (khumam, GPL v3).
package com.kirbyletsgo.snesduo.controls

import com.kirbyletsgo.snesduo.engine.SnesButtons
import java.util.concurrent.atomic.AtomicInteger

/** What [InputMapper.onKey] did with a key event. */
sealed interface KeyResult {
    /** Not ours: let the system handle it. */
    data object Ignored : KeyResult

    /** Handled (a game key, a held action, or swallowed by a hotkey hold). */
    data object Consumed : KeyResult

    /** A one-shot hotkey action to carry out (never a held action). */
    data class Action(val action: HotkeyAction) : KeyResult
}

/**
 * Routes key and joystick events through a [ControlScheme] into SNES buttons, held fast-forward / rewind and hotkey
 * actions. [onKey], [onAxes] and [releaseAll] run on the main thread; the emulation thread calls [buttonsForFrame]
 * once per frame and reads [fastForward] / [rewind].
 *
 * A key event is checked, in order: repeats; the hotkey button; any key while the hotkey button is held (swallowed,
 * or its combo action); releases of swallowed keys; single-key actions; SNES buttons. While the hotkey button is held
 * nothing new reaches the game. A hotkey button that is also a SNES button reaches the game as a [TAP_FRAMES]-frame
 * tap when released without a combo. The d-pad is also driven by the hat and the left stick.
 */
class InputMapper(private val scheme: ControlScheme = ControlScheme.DEFAULT) {
    @Volatile private var pressed = 0

    @Volatile private var axes = 0

    @Volatile var fastForward = false
        private set

    @Volatile var rewind = false
        private set

    private var hotkeyDown = false
    private var comboUsed = false
    private val swallowed = mutableSetOf<Int>()
    private val holds = mutableMapOf<Int, HotkeyAction>()
    private val tapFrames = AtomicInteger(0)

    @Volatile private var tapBit = 0

    fun onKey(keyCode: Int, down: Boolean, repeatCount: Int = 0): KeyResult = when {
        repeatCount > 0 -> if (handles(keyCode)) KeyResult.Consumed else KeyResult.Ignored
        keyCode == scheme.hotkeyButton -> hotkeyButton(down)
        down && hotkeyDown -> combo(keyCode)
        !down && swallowed.remove(keyCode) -> release(keyCode)
        else -> plainKey(keyCode, down)
    }

    /** Hat (AXIS_HAT_X/Y) and left stick (AXIS_X/Y), each -1..1. */
    fun onAxes(hatX: Float, hatY: Float, stickX: Float, stickY: Float) {
        axes = dpad(hatX, hatY) or dpad(stickX, stickY)
    }

    /** Emulation thread, once per frame: the SNES buttons to hold this frame. */
    fun buttonsForFrame(): Int {
        val held = pressed or axes
        val tapping = tapFrames.getAndUpdate { if (it > 0) it - 1 else 0 } > 0
        return if (tapping) held or tapBit else held
    }

    /**
     * Lifts everything and forgets any hotkey hold. Call when the window loses focus or the quick menu opens: the
     * matching key-up may go elsewhere and leave a key stuck down.
     */
    fun releaseAll() {
        pressed = 0
        axes = 0
        hotkeyDown = false
        comboUsed = false
        swallowed.clear()
        holds.clear()
        updateHolds()
        tapFrames.set(0)
    }

    private fun hotkeyButton(down: Boolean): KeyResult {
        if (down) {
            hotkeyDown = true
            comboUsed = false
        } else if (hotkeyDown) {
            hotkeyDown = false
            val bit = scheme.hotkeyButton?.let(scheme::gameBitFor)
            if (!comboUsed && bit != null) {
                tapBit = bit
                tapFrames.set(TAP_FRAMES)
            }
        }
        return KeyResult.Consumed
    }

    private fun combo(keyCode: Int): KeyResult {
        comboUsed = true
        swallowed += keyCode
        val action = scheme.hotkeyActionFor(keyCode) ?: return KeyResult.Consumed
        return press(keyCode, action)
    }

    private fun plainKey(keyCode: Int, down: Boolean): KeyResult {
        val action = scheme.singleActionFor(keyCode)
        if (action != null) return if (down) press(keyCode, action) else release(keyCode)
        val bit = scheme.gameBitFor(keyCode) ?: return KeyResult.Ignored
        pressed = if (down) pressed or bit else pressed and bit.inv()
        return KeyResult.Consumed
    }

    private fun press(keyCode: Int, action: HotkeyAction): KeyResult {
        if (!action.held) return KeyResult.Action(action)
        holds[keyCode] = action
        updateHolds()
        return KeyResult.Consumed
    }

    private fun release(keyCode: Int): KeyResult {
        if (holds.remove(keyCode) != null) updateHolds()
        return KeyResult.Consumed
    }

    private fun updateHolds() {
        fastForward = HotkeyAction.FAST_FORWARD in holds.values
        rewind = HotkeyAction.REWIND in holds.values
    }

    private fun handles(keyCode: Int): Boolean = keyCode == scheme.hotkeyButton ||
        hotkeyDown ||
        keyCode in swallowed ||
        scheme.singleActionFor(keyCode) != null ||
        scheme.gameBitFor(keyCode) != null

    private fun dpad(x: Float, y: Float): Int = (if (x < -AXIS_THRESHOLD) SnesButtons.LEFT else 0) or
        (if (x > AXIS_THRESHOLD) SnesButtons.RIGHT else 0) or
        (if (y < -AXIS_THRESHOLD) SnesButtons.UP else 0) or
        (if (y > AXIS_THRESHOLD) SnesButtons.DOWN else 0)

    companion object {
        const val TAP_FRAMES = 3
        private const val AXIS_THRESHOLD = 0.5f
    }
}
