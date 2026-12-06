package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.saves.StateSlots
import java.io.IOException

/**
 * One loaded game on the emulation thread: runs frames, keeps the battery save written ([SramFlushPolicy]), records
 * and steps back through the rewind history ([rewind]; null when rewind is off), and carries out [EmuCommand]s.
 * Emulation thread only. [onSaveError] reports a battery save that couldn't be written (the previous one is kept:
 * writes are atomic, and the save stays "changed" so the next flush retries). [nanoClock] times capture frames.
 */
class GameSession(
    private val core: Core,
    private val slots: StateSlots,
    private val onSaveError: (String) -> Unit,
    private val policy: SramFlushPolicy = SramFlushPolicy(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val rewind: RewindPolicy? = null,
    private val nanoClock: () -> Long = System::nanoTime
) {
    private var failing = false

    /** Emulated frames per normal-speed frame (fast-forward); keeps battery-save timing in wall-clock time. */
    var speed: Int
        get() = policy.speed
        set(value) {
            policy.speed = value
        }

    /** True when this game keeps a rewind history. */
    val canRewind: Boolean get() = rewind != null

    /** Emulated frames between rewind snapshots (4, or 8 after slowing down); 0 when rewind is off. */
    val rewindInterval: Int get() = rewind?.interval ?: 0

    fun runFrame(buttons: Int) {
        val start = nanoClock()
        core.runFrame(buttons)
        val r = rewind
        if (r != null && r.shouldCapture() && core.rewindCapture()) r.recordCapture(nanoClock() - start, speed)
        if (policy.onFrame(core::sramChanged)) flushSram()
    }

    /**
     * Steps back to the newest snapshot and runs one frame from there with no buttons held, which draws its picture.
     * These frames are invisible to the battery-save policy: rewinding past an in-game save brings back the older
     * battery RAM, which is written once playing on (or pausing) finds it changed, exactly as after loading a state.
     * False when rewind is off or there is nothing to step back to.
     */
    fun rewindStep(): Boolean {
        val r = rewind ?: return false
        if (!core.rewindStep()) return false
        core.runFrame(0)
        r.onRewound()
        return true
    }

    /** Writes the battery save if it changed since it was last written (pause, quit). */
    fun flushSramIfChanged() {
        if (core.sramChanged()) flushSram()
    }

    /**
     * Carries out [command]. A slot outside [StateSlots.SLOTS] fails, and so does a command its caller
     * [cancelled][EmuCommand.Answered.cancelled]; an exception thrown by `done` is dropped.
     */
    fun execute(command: EmuCommand) {
        if (command is EmuCommand.Answered && command.cancelled) {
            answer(command.done, false)
            return
        }
        when (command) {
            is EmuCommand.SaveState -> answer(command.done, command.slot in StateSlots.SLOTS && saveState(command.slot))
            is EmuCommand.LoadState -> answer(command.done, command.slot in StateSlots.SLOTS && loadState(command.slot))
            EmuCommand.FlushSram -> flushSramIfChanged()
            EmuCommand.Reset -> core.reset()
        }
    }

    private fun flushSram() {
        if (core.flushSram()) {
            failing = false
        } else {
            // Report a streak of failures once, not on every retry.
            if (!failing) onSaveError("Couldn't write the battery save; the previous one is kept")
            failing = true
        }
        policy.flushed()
    }

    private fun saveState(slot: Int): Boolean {
        val size = core.stateSize()
        if (size <= 0) return false
        val blob = ByteArray(size)
        if (!core.saveState(blob)) return false
        return try {
            slots.write(slot, blob, clock(), coreStateSize = size)
            true
        } catch (ignored: IOException) {
            false
        }
    }

    /**
     * Hands the slot's blob to the core unless the slot is empty or corrupt, or was saved by a core whose state size
     * differs from the running one (another bsnes build, or another game's coprocessor layout). The video buffer
     * keeps showing the pre-load picture until the next frame runs. Loading a state also restores the cartridge RAM it
     * was saved with, so the next battery-save flush writes that older RAM over `game.srm` (normal emulator behaviour;
     * Plan 2b may add a confirmation or a backup).
     */
    private fun loadState(slot: Int): Boolean {
        val state = slots.readState(slot) ?: return false
        if (state.coreStateSize != core.stateSize() || state.payload.size != state.coreStateSize) return false
        return core.loadState(state.payload)
    }

    companion object {
        /** Calls a command's callback; a bug in the UI's callback must not take down the emulation thread. */
        fun answer(done: (Boolean) -> Unit, ok: Boolean) {
            runCatching { done(ok) }
        }
    }
}
