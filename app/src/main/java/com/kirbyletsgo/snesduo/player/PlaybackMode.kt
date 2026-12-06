package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.settings.GlobalSettings

/** What the emulation loop does next: step back through the rewind history, or run frames at [speed] (1..4). */
data class PlaybackMode(val rewinding: Boolean, val speed: Int) {
    /** Fast-forward and rewind both drop the core's audio. */
    val muted: Boolean get() = rewinding || speed > 1

    companion object {
        /**
         * Rewind wins when both holds are down, but only with a history to step through ([canRewind]: rewind on and
         * set up for this game). [ffSpeed] is clamped to the supported speeds.
         */
        fun of(rewindHeld: Boolean, canRewind: Boolean, fastForwardHeld: Boolean, ffSpeed: Int): PlaybackMode {
            val rewinding = rewindHeld && canRewind
            val speed = if (!rewinding && fastForwardHeld) ffSpeed.coerceIn(GlobalSettings.FF_SPEEDS) else 1
            return PlaybackMode(rewinding, speed)
        }
    }
}
