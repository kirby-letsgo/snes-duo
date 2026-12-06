package com.kirbyletsgo.snesduo.player

/**
 * When to record a rewind snapshot, and when to record them less often. [shouldCapture] is asked once per emulated
 * frame and says yes every [interval] frames: [BASE_INTERVAL] at first. The cost of each capture frame (emulating the
 * frame plus taking the snapshot) is reported to [recordCapture]; once [overLimit] of the last [window] judged capture
 * frames took longer than a frame lasts ([frameNanos]), the interval doubles to [DEGRADED_INTERVAL] for the rest of the
 * game. Fast-forwarded frames run back to back on purpose and are not judged, nor are the first [warmupFrames] frames
 * (the core and the JIT are still warming up). Not thread-safe: emulation thread only.
 */
class RewindPolicy(
    private val frameNanos: Long,
    private val window: Int = 16,
    private val overLimit: Int = 8,
    private val warmupFrames: Int = 120
) {
    init {
        require(frameNanos > 0) { "frameNanos must be positive" }
        require(overLimit in 1..window) { "overLimit must be 1..window" }
    }

    /** Emulated frames between snapshots. */
    var interval: Int = BASE_INTERVAL
        private set

    val degraded: Boolean get() = interval > BASE_INTERVAL

    private var frames = 0L
    private var sinceCapture = 0
    private val late = BooleanArray(window)
    private var judged = 0
    private var lateCount = 0

    /** Call once per emulated frame, after running it. True: record a snapshot now. */
    fun shouldCapture(): Boolean {
        frames++
        if (++sinceCapture < interval) return false
        sinceCapture = 0
        return true
    }

    /** A capture frame took [nanos] at [speed] (1 normally). True when this doubled the interval. */
    fun recordCapture(nanos: Long, speed: Int): Boolean {
        if (degraded || speed != 1 || frames <= warmupFrames) return false
        val slot = judged % window
        if (late[slot]) lateCount--
        late[slot] = nanos > frameNanos
        if (late[slot]) lateCount++
        judged++
        if (lateCount < overLimit) return false
        interval = DEGRADED_INTERVAL
        return true
    }

    /** The game just stepped back: wait a full interval from here before the next snapshot. */
    fun onRewound() {
        sinceCapture = 0
    }

    companion object {
        const val BASE_INTERVAL = 4
        const val DEGRADED_INTERVAL = 8
    }
}
