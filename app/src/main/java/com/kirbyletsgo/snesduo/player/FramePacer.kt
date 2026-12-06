package com.kirbyletsgo.snesduo.player

/**
 * Paces emulated frames to the game's own rate on the system clock. Call [delayNanos] after each frame
 * with the current time; sleep for the result. More than [MAX_BEHIND_FRAMES] behind (a hitch, a pause)
 * it resyncs rather than running frames back-to-back to catch up. [speed] > 1 runs that many times
 * faster (fast-forward).
 */
class FramePacer(fps: Double) {
    private val baseFrameNanos = (1_000_000_000.0 / fps).toLong()
    private var frameNanos = baseFrameNanos
    private var next = UNSET

    /** Emulated frames per real frame time: 1 normally, 2–4 while fast-forwarding. Changing it resyncs. */
    var speed: Int = 1
        set(value) {
            require(value >= 1) { "Speed must be at least 1, was $value" }
            if (value == field) return
            field = value
            frameNanos = baseFrameNanos / value
            next = UNSET
        }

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
