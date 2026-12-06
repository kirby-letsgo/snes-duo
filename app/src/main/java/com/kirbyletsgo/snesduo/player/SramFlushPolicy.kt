package com.kirbyletsgo.snesduo.player

/**
 * When to write the battery save while playing. Asks "did battery RAM change?" every [checkEvery] frames; once a
 * change has been seen for [settleFrames] (a game's save routine writes over several frames) and at least
 * [minGapFrames] have passed since the last flush (some games write SRAM constantly; this caps flash wear), it
 * answers true. Pausing and quitting flush regardless (see GameSession). Not thread-safe: emulation thread only.
 *
 * All gaps are counted in normal-speed frames of wall-clock time: at [speed] 2 (fast-forward) each emulated frame
 * counts as half a frame, so fast-forwarding doesn't flush more often or wear the flash faster.
 */
class SramFlushPolicy(
    private val checkEvery: Int = 30,
    private val settleFrames: Int = 60,
    private val minGapFrames: Int = 600
) {
    init {
        require(checkEvery > 0) { "checkEvery must be positive" }
    }

    /** Emulated frames per normal-speed frame: 1 normally, 2–4 while fast-forwarding. */
    var speed: Int = 1
        set(value) {
            require(value >= 1) { "Speed must be at least 1, was $value" }
            field = value
        }

    // Time in ticks (TICKS_PER_FRAME per normal-speed frame), so every speed up to 10 divides a frame exactly.
    private var now = 0L
    private var nextCheck = checkEvery * TICKS_PER_FRAME
    private var dirtySince = NOT_DIRTY
    private var lastFlush = -minGapFrames * TICKS_PER_FRAME

    /** Call once per emulated frame. [changed] is only called on check frames. True: flush now, then call [flushed]. */
    fun onFrame(changed: () -> Boolean): Boolean {
        now += TICKS_PER_FRAME / speed
        if (now < nextCheck) return false
        nextCheck += checkEvery * TICKS_PER_FRAME
        if (!changed()) {
            dirtySince = NOT_DIRTY
            return false
        }
        if (dirtySince == NOT_DIRTY) dirtySince = now
        return now - dirtySince >= settleFrames * TICKS_PER_FRAME && now - lastFlush >= minGapFrames * TICKS_PER_FRAME
    }

    /** The battery save was just written (by this policy's request, or on pause). */
    fun flushed() {
        lastFlush = now
        dirtySince = NOT_DIRTY
    }

    private companion object {
        const val NOT_DIRTY = -1L
        const val TICKS_PER_FRAME = 2520L // lcm(1..10)
    }
}
