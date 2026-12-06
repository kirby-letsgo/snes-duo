package com.kirbyletsgo.snesduo.player

/**
 * When to write the battery save while playing. Asks "did battery RAM change?" every [checkEvery] frames; once a
 * change has been seen for [settleFrames] (a game's save routine writes over several frames) and at least
 * [minGapFrames] have passed since the last flush (some games write SRAM constantly; this caps flash wear), it
 * answers true. Pausing and quitting flush regardless (see GameSession). Not thread-safe: emulation thread only.
 *
 * All gaps are counted in emulated frames, so under fast-forward they shrink in wall-clock time: Plan 2b must feed
 * real elapsed time or scale these values when the speed changes.
 */
class SramFlushPolicy(
    private val checkEvery: Int = 30,
    private val settleFrames: Int = 60,
    private val minGapFrames: Int = 600
) {
    init {
        require(checkEvery > 0) { "checkEvery must be positive" }
    }

    private var frame = 0L
    private var dirtySince = NOT_DIRTY
    private var lastFlush = -minGapFrames.toLong()

    /** Call once per emulated frame. [changed] is only called on check frames. True: flush now, then call [flushed]. */
    fun onFrame(changed: () -> Boolean): Boolean {
        frame++
        if (frame % checkEvery != 0L) return false
        if (!changed()) {
            dirtySince = NOT_DIRTY
            return false
        }
        if (dirtySince == NOT_DIRTY) dirtySince = frame
        return frame - dirtySince >= settleFrames && frame - lastFlush >= minGapFrames
    }

    /** The battery save was just written (by this policy's request, or on pause). */
    fun flushed() {
        lastFlush = frame
        dirtySince = NOT_DIRTY
    }

    private companion object {
        const val NOT_DIRTY = -1L
    }
}
