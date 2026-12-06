package com.kirbyletsgo.snesduo.player

/**
 * Paces emulated frames to the game's own rate on the system clock. Call [delayNanos] after each frame
 * with the current time; sleep for the result. More than [MAX_BEHIND_FRAMES] behind (a hitch, a pause)
 * it resyncs rather than running frames back-to-back to catch up.
 */
class FramePacer(fps: Double) {
    private val frameNanos = (1_000_000_000.0 / fps).toLong()
    private var next = UNSET

    fun delayNanos(now: Long): Long {
        if (next == UNSET) next = now
        next += frameNanos
        val delay = next - now
        if (delay < -frameNanos * MAX_BEHIND_FRAMES) {
            next = now
            return 0
        }
        return maxOf(0, delay)
    }

    fun reset() {
        next = UNSET
    }

    private companion object {
        const val UNSET = Long.MIN_VALUE
        const val MAX_BEHIND_FRAMES = 4
    }
}
