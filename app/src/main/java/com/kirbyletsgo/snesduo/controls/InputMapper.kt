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
 * tap when released without a combo. While it is held only keys the scheme knows are swallowed (others stay with the
 * system) and the d-pad axes are ignored.
 *
 * The d-pad is also driven by hats and left sticks, tracked per input device and OR-ed together so one idle pad can't
 * cancel another. Per axis the hat wins over the stick; the stick has hysteresis (on at 0.5, off below 0.35); opposite
 * directions cancel.
 */
class InputMapper(private val scheme: ControlScheme = ControlScheme.DEFAULT) {
    @Volatile private var pressed = 0

    @Volatile private var axes = 0

    @Volatile var fastForward = false
        private set

    @Volatile var rewind = false
        private set

    @Volatile private var hotkeyDown = false
    private var comboUsed = false
    private val swallowed = mutableSetOf<Int>()
    private val holds = mutableMapOf<Int, HotkeyAction>()
    private val devices = mutableMapOf<Int, DeviceAxes>()
    private val tapFrames = AtomicInteger(0)

    @Volatile private var tapBit = 0

    fun onKey(keyCode: Int, down: Boolean, repeatCount: Int = 0): KeyResult = when {
        repeatCount > 0 -> if (handles(keyCode)) KeyResult.Consumed else KeyResult.Ignored
        keyCode == scheme.hotkeyButton -> hotkeyButton(down)
        down && hotkeyDown -> combo(keyCode)
        !down && swallowed.remove(keyCode) -> release(keyCode)
        else -> plainKey(keyCode, down)
    }

    /** Hat (AXIS_HAT_X/Y) and left stick (AXIS_X/Y) of input device [deviceId], each -1..1. */
    fun onAxes(hatX: Float, hatY: Float, stickX: Float, stickY: Float, deviceId: Int = 0) {
        devices.getOrPut(deviceId) { DeviceAxes() }.update(hatX, hatY, stickX, stickY)
        axes = devices.values.fold(0) { acc, d -> acc or d.bits }
    }

    /** Forget a disconnected device's axes. */
    fun onDeviceRemoved(deviceId: Int) {
        if (devices.remove(deviceId) != null) axes = devices.values.fold(0) { acc, d -> acc or d.bits }
    }

    /** Emulation thread, once per frame: the SNES buttons to hold this frame. */
    fun buttonsForFrame(): Int {
        val held = cancelOpposites(pressed or if (hotkeyDown) 0 else axes)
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
        devices.clear()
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
        if (!known(keyCode)) return KeyResult.Ignored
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

    private fun known(keyCode: Int): Boolean = scheme.singleActionFor(keyCode) != null ||
        scheme.hotkeyActionFor(keyCode) != null ||
        scheme.gameBitFor(keyCode) != null

    private fun handles(keyCode: Int): Boolean =
        keyCode == scheme.hotkeyButton || keyCode in swallowed || known(keyCode)

    private fun cancelOpposites(bits: Int): Int {
        var out = bits
        if (out and SnesButtons.LEFT != 0 && out and SnesButtons.RIGHT != 0) {
            out = out and (SnesButtons.LEFT or SnesButtons.RIGHT).inv()
        }
        if (out and SnesButtons.UP != 0 && out and SnesButtons.DOWN != 0) {
            out = out and (SnesButtons.UP or SnesButtons.DOWN).inv()
        }
        return out
    }

    /** One device's d-pad state: hat direction per axis (-1/0/1) beats the stick's, which has hysteresis. */
    private class DeviceAxes {
        var bits = 0
            private set
        private var stickX = 0
        private var stickY = 0

        fun update(hatX: Float, hatY: Float, newStickX: Float, newStickY: Float) {
            stickX = stickDirection(newStickX, stickX)
            stickY = stickDirection(newStickY, stickY)
            val x = hatDirection(hatX).takeIf { it != 0 } ?: stickX
            val y = hatDirection(hatY).takeIf { it != 0 } ?: stickY
            bits = (if (x < 0) SnesButtons.LEFT else 0) or (if (x > 0) SnesButtons.RIGHT else 0) or
                (if (y < 0) SnesButtons.UP else 0) or (if (y > 0) SnesButtons.DOWN else 0)
        }

        private fun hatDirection(v: Float): Int = if (v < -AXIS_ENTER) {
            -1
        } else if (v > AXIS_ENTER) {
            1
        } else {
            0
        }

        private fun stickDirection(v: Float, previous: Int): Int = when {
            previous != 0 && v * previous > AXIS_EXIT -> previous
            v < -AXIS_ENTER -> -1
            v > AXIS_ENTER -> 1
            else -> 0
        }
    }

    companion object {
        const val TAP_FRAMES = 3
        private const val AXIS_ENTER = 0.5f
        private const val AXIS_EXIT = 0.35f
    }
}
