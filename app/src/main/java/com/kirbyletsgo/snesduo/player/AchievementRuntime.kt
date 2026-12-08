package com.kirbyletsgo.snesduo.player

/**
 * RetroAchievements for one game, driven by [GameSession] on the emulation thread. [close] may be called more than
 * once: EmuThread calls it again in case the game never started.
 */
interface AchievementRuntime {
    /** The game is loaded from [romPath] (the staged ROM): identify it and start. */
    fun start(romPath: String)

    /** After each emulated frame. */
    fun afterFrame()

    /** About every 16 ms while paused. */
    fun whilePaused()

    /** The console was reset. */
    fun onConsoleReset()

    /** A state load or a rewind step brought back older memory. */
    fun onProgressRestored()

    /** Before the game unloads. */
    fun close()
}
