package com.kirbyletsgo.snesduo.player

/** When the player keeps the game paused. Pure. */
object GamePause {
    /** Paused unless the player is in front ([started]) with neither the quick menu nor a consent question open. */
    fun paused(started: Boolean, menuOpen: Boolean, asking: Boolean): Boolean = !started || menuOpen || asking
}
