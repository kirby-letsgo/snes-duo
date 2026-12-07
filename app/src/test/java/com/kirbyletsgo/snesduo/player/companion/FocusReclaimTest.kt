package com.kirbyletsgo.snesduo.player.companion

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusReclaimTest {
    private fun reclaim(
        started: Boolean = true,
        finishing: Boolean = false,
        topResumed: Boolean = false,
        menuOpen: Boolean = false,
        editingText: Boolean = false,
        asking: Boolean = false
    ) = FocusReclaim.shouldReclaim(started, finishing, topResumed, menuOpen, editingText, asking)

    @Test fun `the running game takes focus back from the companion`() = assertTrue(reclaim())

    @Test fun `not while the player types in a pack's text field`() = assertFalse(reclaim(editingText = true))

    @Test fun `not when the game is already top, stopped, finishing or in its menu`() {
        assertFalse(reclaim(topResumed = true))
        assertFalse(reclaim(started = false))
        assertFalse(reclaim(finishing = true))
        assertFalse(reclaim(menuOpen = true))
    }

    @Test fun `a consent question on the game's screen still takes focus back, so the controller can answer it`() {
        assertTrue(reclaim(asking = true))
        assertFalse(reclaim(asking = true, menuOpen = true))
    }
}
