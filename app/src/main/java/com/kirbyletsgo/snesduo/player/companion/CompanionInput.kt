package com.kirbyletsgo.snesduo.player.companion

import android.view.KeyEvent
import android.view.MotionEvent

/** The game's controller handling, given to the companion windows so input reaches the game from either screen. */
class CompanionInput(
    val onKey: (KeyEvent) -> Boolean,
    val onMotion: (MotionEvent) -> Boolean,
    /** CompanionActivity became Android's top activity: the game should take focus back. */
    val onBecameTop: () -> Unit
)
