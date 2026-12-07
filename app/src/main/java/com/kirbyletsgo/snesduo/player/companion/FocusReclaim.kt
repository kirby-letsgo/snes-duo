package com.kirbyletsgo.snesduo.player.companion

/**
 * Whether the game should take controller focus back from the companion activity (gba-duo's reclaim): only while the
 * game runs in front of the player with no menu open, isn't already the top activity, and the player isn't typing in
 * one of the pack's text fields (which needs the companion window focused). A consent question ([asking]) doesn't
 * stop it: the question is on the game's screen and only the controller there can answer it.
 */
object FocusReclaim {
    @Suppress("LongParameterList")
    fun shouldReclaim(
        started: Boolean,
        finishing: Boolean,
        topResumed: Boolean,
        menuOpen: Boolean,
        editingText: Boolean,
        @Suppress("UNUSED_PARAMETER") asking: Boolean = false
    ): Boolean = started && !finishing && !topResumed && !menuOpen && !editingText
}
