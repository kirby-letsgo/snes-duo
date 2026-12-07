package com.kirbyletsgo.snesduo.player.companion

/**
 * Whether the game should take controller focus back from the companion activity (gba-duo's reclaim): only while the
 * game runs in front of the player with no menu open, isn't already the top activity, and the player isn't typing in
 * one of the pack's text fields (which needs the companion window focused).
 */
object FocusReclaim {
    @Suppress("LongParameterList")
    fun shouldReclaim(
        started: Boolean,
        finishing: Boolean,
        topResumed: Boolean,
        menuOpen: Boolean,
        editingText: Boolean
    ): Boolean = started && !finishing && !topResumed && !menuOpen && !editingText
}
