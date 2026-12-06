package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.saves.StateSlots
import java.io.IOException

/**
 * One loaded game on the emulation thread: runs frames, keeps the battery save written ([SramFlushPolicy]), and
 * carries out [EmuCommand]s. Emulation thread only. [onSaveError] reports a battery save that couldn't be written
 * (the previous one is kept: writes are atomic, and the save stays "changed" so the next flush retries).
 */
class GameSession(
    private val core: Core,
    private val slots: StateSlots,
    private val onSaveError: (String) -> Unit,
    private val policy: SramFlushPolicy = SramFlushPolicy(),
    private val clock: () -> Long = System::currentTimeMillis
) {
    fun runFrame(buttons: Int) {
        core.runFrame(buttons)
        if (policy.onFrame(core::sramChanged)) flushSram()
    }

    /** Writes the battery save if it changed since it was last written (pause, quit). */
    fun flushSramIfChanged() {
        if (core.sramChanged()) flushSram()
    }

    fun execute(command: EmuCommand) {
        when (command) {
            is EmuCommand.SaveState -> command.done(saveState(command.slot))
            is EmuCommand.LoadState -> command.done(loadState(command.slot))
            EmuCommand.FlushSram -> flushSramIfChanged()
        }
    }

    private fun flushSram() {
        if (!core.flushSram()) onSaveError("Couldn't write the battery save; the previous one is kept")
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
     * keeps showing the pre-load picture until the next frame runs.
     */
    private fun loadState(slot: Int): Boolean {
        val state = slots.readState(slot) ?: return false
        if (state.coreStateSize != core.stateSize() || state.payload.size != state.coreStateSize) return false
        return core.loadState(state.payload)
    }
}
