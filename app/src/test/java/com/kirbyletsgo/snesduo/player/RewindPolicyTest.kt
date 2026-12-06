package com.kirbyletsgo.snesduo.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RewindPolicyTest {
    private val frame = 16_000_000L
    private val fast = frame / 2
    private val slow = frame + 1

    /** Policy past its warm-up, so every capture is judged. */
    private fun warmPolicy(window: Int = 4, overLimit: Int = 2) =
        RewindPolicy(frameNanos = frame, window = window, overLimit = overLimit, warmupFrames = 0)

    /** Runs frames until the next capture and reports it took [nanos]; returns recordCapture's answer. */
    private fun RewindPolicy.nextCapture(nanos: Long, speed: Int = 1): Boolean {
        while (!shouldCapture()) Unit
        return recordCapture(nanos, speed)
    }

    @Test fun `captures every fourth frame`() {
        val policy = warmPolicy()
        val answers = List(12) { policy.shouldCapture() }
        assertEquals(listOf(false, false, false, true, false, false, false, true, false, false, false, true), answers)
    }

    @Test fun `stepping back restarts the count`() {
        val policy = warmPolicy()
        repeat(3) { policy.shouldCapture() }
        policy.onRewound()
        assertEquals(listOf(false, false, false, true), List(4) { policy.shouldCapture() })
    }

    @Test fun `repeatedly late captures double the interval once`() {
        val policy = warmPolicy(window = 4, overLimit = 2)
        assertFalse(policy.nextCapture(slow))
        assertTrue(policy.nextCapture(slow))
        assertTrue(policy.degraded)
        assertEquals(8, policy.interval)
        assertFalse(policy.nextCapture(slow)) // never past 8
        assertEquals(8, policy.interval)
        assertEquals(List(7) { false } + true, List(8) { policy.shouldCapture() })
    }

    @Test fun `occasional late captures within the window are tolerated`() {
        val policy = warmPolicy(window = 4, overLimit = 2)
        repeat(10) {
            assertFalse(policy.nextCapture(slow))
            repeat(3) { assertFalse(policy.nextCapture(fast)) }
        }
        assertEquals(4, policy.interval)
    }

    @Test fun `fast-forwarded captures are not judged`() {
        val policy = warmPolicy(window = 4, overLimit = 1)
        assertFalse(policy.nextCapture(slow, speed = 3))
        assertEquals(4, policy.interval)
    }

    @Test fun `captures during warm-up are not judged`() {
        val policy = RewindPolicy(frameNanos = frame, window = 4, overLimit = 1, warmupFrames = 8)
        assertFalse(policy.nextCapture(slow)) // frame 4
        assertFalse(policy.nextCapture(slow)) // frame 8
        assertTrue(policy.nextCapture(slow)) // frame 12
    }

    @Test(expected = IllegalArgumentException::class)
    fun `over limit larger than the window is rejected`() {
        RewindPolicy(frameNanos = frame, window = 4, overLimit = 5)
    }
}
