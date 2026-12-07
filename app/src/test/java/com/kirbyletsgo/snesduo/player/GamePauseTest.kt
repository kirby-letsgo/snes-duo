package com.kirbyletsgo.snesduo.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamePauseTest {
    @Test fun `the game runs only when started with no menu and no question`() {
        assertFalse(GamePause.paused(started = true, menuOpen = false, asking = false))
        assertTrue(GamePause.paused(started = false, menuOpen = false, asking = false))
        assertTrue(GamePause.paused(started = true, menuOpen = true, asking = false))
        assertTrue(GamePause.paused(started = true, menuOpen = false, asking = true))
    }
}
