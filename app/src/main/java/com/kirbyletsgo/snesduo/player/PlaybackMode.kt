package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.settings.GlobalSettings

/** What the emulation loop does next: step back through the rewind history, or run frames at [speed] (1..4). */
data class PlaybackMode(val rewinding: Boolean, val speed: Int) {
    /** Fast-forward and rewind both drop the core's audio. */
    val muted: Boolean get() = rewinding || speed > 1

    companion object {
        /**
         * Rewind wins when both holds are down, but only when rewind is enabled for this game ([canRewind]: on in
         * Settings and its memory set up). Whether anything is recorded yet doesn't matter here: holding rewind with
         * an empty history still means rewinding, which freezes the game (see EmuThread). [ffSpeed] is clamped to the
         * supported speeds.
         */
        fun of(rewindHeld: Boolean, canRewind: Boolean, fastForwardHeld: Boolean, ffSpeed: Int): PlaybackMode {
            val rewinding = rewindHeld && canRewind
            val speed = if (!rewinding && fastForwardHeld) ffSpeed.coerceIn(GlobalSettings.FF_SPEEDS) else 1
            return PlaybackMode(rewinding, speed)
        }
    }
}
