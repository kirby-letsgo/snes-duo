package com.kirbyletsgo.snesduo.player

/** Work the UI asks the emulation thread to do between frames (also while paused). */
sealed interface EmuCommand {
    /**
     * A command whose caller waits for [done]. A caller that gave up waiting sets [cancelled]; a cancelled command
     * that hasn't started yet doesn't run and gets `done(false)`.
     */
    sealed class Answered(val done: (Boolean) -> Unit) : EmuCommand {
        @Volatile var cancelled = false
    }

    /** Saves a state to [slot] (1..9). [done] runs on the emulation thread with true on success. */
    class SaveState(val slot: Int, done: (Boolean) -> Unit = {}) : Answered(done)

    /** Loads the state in [slot]. [done] gets false for an empty, unreadable or incompatible slot. */
    class LoadState(val slot: Int, done: (Boolean) -> Unit = {}) : Answered(done)

    /** Writes the battery save now if it changed. */
    data object FlushSram : EmuCommand

    /** Presses the console's reset button: the game restarts, battery RAM is kept. */
    data object Reset : EmuCommand
}
