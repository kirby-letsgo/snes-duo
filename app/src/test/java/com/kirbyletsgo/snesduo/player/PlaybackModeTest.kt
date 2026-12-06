package com.kirbyletsgo.snesduo.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackModeTest {
    @Test fun `nothing held plays at normal speed with sound`() {
        val mode = PlaybackMode.of(rewindHeld = false, canRewind = true, fastForwardHeld = false, ffSpeed = 3)
        assertEquals(PlaybackMode(rewinding = false, speed = 1), mode)
        assertFalse(mode.muted)
    }

    @Test fun `fast-forward runs at the chosen speed, muted`() {
        val mode = PlaybackMode.of(rewindHeld = false, canRewind = true, fastForwardHeld = true, ffSpeed = 3)
        assertEquals(PlaybackMode(rewinding = false, speed = 3), mode)
        assertTrue(mode.muted)
    }

    @Test fun `rewind wins over fast-forward and is muted`() {
        val mode = PlaybackMode.of(rewindHeld = true, canRewind = true, fastForwardHeld = true, ffSpeed = 4)
        assertEquals(PlaybackMode(rewinding = true, speed = 1), mode)
        assertTrue(mode.muted)
    }

    @Test fun `rewind held with rewind disabled is ignored`() {
        assertEquals(
            PlaybackMode(rewinding = false, speed = 1),
            PlaybackMode.of(rewindHeld = true, canRewind = false, fastForwardHeld = false, ffSpeed = 2)
        )
        assertEquals(
            PlaybackMode(rewinding = false, speed = 2),
            PlaybackMode.of(rewindHeld = true, canRewind = false, fastForwardHeld = true, ffSpeed = 2)
        )
    }

    @Test fun `out-of-range speed is clamped`() {
        val mode = PlaybackMode.of(rewindHeld = false, canRewind = false, fastForwardHeld = true, ffSpeed = 9)
        assertEquals(4, mode.speed)
    }
}
