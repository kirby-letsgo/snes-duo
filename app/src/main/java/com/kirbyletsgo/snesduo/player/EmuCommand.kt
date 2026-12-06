package com.kirbyletsgo.snesduo.player

/** Work the UI asks the emulation thread to do between frames (also while paused). */
sealed interface EmuCommand {
    /** Saves a state to [slot] (1..9). [done] runs on the emulation thread with true on success. */
    class SaveState(val slot: Int, val done: (Boolean) -> Unit = {}) : EmuCommand

    /** Loads the state in [slot]. [done] gets false for an empty, unreadable or incompatible slot. */
    class LoadState(val slot: Int, val done: (Boolean) -> Unit = {}) : EmuCommand

    /** Writes the battery save now if it changed. */
    data object FlushSram : EmuCommand

    /** Presses the console's reset button: the game restarts, battery RAM is kept. */
    data object Reset : EmuCommand
}
