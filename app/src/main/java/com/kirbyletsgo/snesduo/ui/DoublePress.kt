package com.kirbyletsgo.snesduo.ui

import android.os.SystemClock

/** "Press again to confirm": [press] is true for a second press within [windowMs] of the first. Main thread only. */
class DoublePress(private val windowMs: Long = WINDOW_MS, private val clock: () -> Long = SystemClock::uptimeMillis) {
    private var first: Long? = null

    fun press(): Boolean {
        val now = clock()
        val previous = first
        return if (previous != null && now - previous <= windowMs) {
            first = null
            true
        } else {
            first = now
            false
        }
    }

    companion object {
        const val WINDOW_MS = 2_000L
    }
}
