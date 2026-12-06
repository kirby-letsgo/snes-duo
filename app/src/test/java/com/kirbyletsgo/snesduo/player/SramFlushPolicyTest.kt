package com.kirbyletsgo.snesduo.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SramFlushPolicyTest {
    /** Runs [frames] frames; returns the frame numbers (1-based) on which a flush was requested. */
    private fun SramFlushPolicy.run(frames: Int, changed: (Int) -> Boolean): List<Int> {
        val flushes = mutableListOf<Int>()
        for (f in 1..frames) {
            if (onFrame { changed(f) }) {
                flushes += f
                flushed()
            }
        }
        return flushes
    }

    @Test fun `asks only every checkEvery frames`() {
        var asked = 0
        val policy = SramFlushPolicy(checkEvery = 30, settleFrames = 60, minGapFrames = 600)
        repeat(300) {
            policy.onFrame {
                asked++
                false
            }
        }
        assertEquals(10, asked)
    }

    @Test fun `never flushes while nothing changed`() {
        val policy = SramFlushPolicy(checkEvery = 30, settleFrames = 60, minGapFrames = 600)
        assertEquals(emptyList<Int>(), policy.run(2000) { false })
    }

    @Test fun `flushes once a change has been seen for settleFrames`() {
        val policy = SramFlushPolicy(checkEvery = 30, settleFrames = 60, minGapFrames = 600)
        var onDisk = true
        val flushes = mutableListOf<Int>()
        for (f in 1..300) {
            if (f == 40) onDisk = false // the game saved
            if (policy.onFrame { !onDisk }) {
                flushes += f
                policy.flushed()
                onDisk = true
            }
        }
        // Checks run on frames 30, 60, 90…: first seen dirty at 60, settled 60 frames later.
        assertEquals(listOf(120), flushes)
    }

    @Test fun `continuous writers are flushed at most every minGapFrames`() {
        val policy = SramFlushPolicy(checkEvery = 30, settleFrames = 60, minGapFrames = 600)
        val flushes = policy.run(2000) { true }
        // First seen at 30, settled at 90; then each new dirty spell must also wait 600 frames after the last flush.
        assertEquals(listOf(90, 690, 1290, 1890), flushes)
    }

    @Test fun `a change undone before it settles is forgotten`() {
        val policy = SramFlushPolicy(checkEvery = 10, settleFrames = 30, minGapFrames = 0)
        val flushes = policy.run(100) { f -> f in 10..20 }
        assertEquals(emptyList<Int>(), flushes)
    }

    @Test fun `flushed resets the dirty clock`() {
        val policy = SramFlushPolicy(checkEvery = 1, settleFrames = 2, minGapFrames = 0)
        assertFalse(policy.onFrame { true })
        policy.flushed()
        assertFalse(policy.onFrame { true })
        assertFalse(policy.onFrame { true })
        assertEquals(true, policy.onFrame { true })
    }

    @Test fun `under fast-forward every gap is measured in normal-speed frames`() {
        val policy = SramFlushPolicy(checkEvery = 30, settleFrames = 60, minGapFrames = 600)
        policy.speed = 2
        val flushes = policy.run(4000) { true }
        // Same wall-clock schedule as at speed 1 (checks every 30 real frames, settled at 90, then every 600):
        // twice as many emulated frames.
        assertEquals(listOf(180, 1380, 2580, 3780), flushes)
    }

    @Test fun `changing speed keeps the time already counted`() {
        val policy = SramFlushPolicy(checkEvery = 30, settleFrames = 60, minGapFrames = 0)
        val first = policy.run(30) { true } // first seen dirty on frame 30
        policy.speed = 2
        val after = policy.run(200) { true }
        assertEquals(emptyList<Int>(), first)
        // 60 more real frames to settle = 120 emulated frames at speed 2.
        assertEquals(120, after.first())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `speed below one is rejected`() {
        SramFlushPolicy().speed = 0
    }
}
