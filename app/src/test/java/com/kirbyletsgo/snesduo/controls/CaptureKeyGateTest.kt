package com.kirbyletsgo.snesduo.controls

import com.kirbyletsgo.snesduo.controls.CaptureKeyGate.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureKeyGateTest {
    private val gate = CaptureKeyGate()
    private val a = 96
    private val b = 97

    private fun down(key: Int, capturing: Boolean, repeat: Int = 0) = gate.onKey(key, true, false, repeat, capturing)

    private fun up(key: Int, capturing: Boolean) = gate.onKey(key, false, true, 0, capturing)

    @Test
    fun `passes everything through when not capturing`() {
        assertEquals(Verdict.PASS, down(a, capturing = false))
        assertEquals(Verdict.PASS, up(a, capturing = false))
    }

    @Test
    fun `the press that opened the capture is not assigned`() {
        down(a, capturing = false)
        gate.captureStarted()
        assertEquals(Verdict.SWALLOW, down(a, capturing = true, repeat = 1))
        assertEquals(Verdict.SWALLOW, up(a, capturing = true))
        assertEquals(Verdict.DELIVER, down(a, capturing = true))
    }

    @Test
    fun `a fresh press of the opening key is delivered`() {
        down(a, capturing = false)
        gate.captureStarted()
        assertEquals(Verdict.DELIVER, down(a, capturing = true))
    }

    @Test
    fun `other keys are delivered while capturing`() {
        gate.captureStarted()
        assertEquals(Verdict.DELIVER, down(b, capturing = true))
        assertEquals(Verdict.DELIVER, up(b, capturing = true))
    }

    @Test
    fun `a key still held when the capture ends is swallowed on release`() {
        gate.captureStarted()
        down(b, capturing = true)
        gate.captureEnded()
        assertEquals(Verdict.SWALLOW, up(b, capturing = false))
        assertEquals(Verdict.PASS, up(b, capturing = false))
    }

    @Test
    fun `a key released before the capture ends is not swallowed later`() {
        gate.captureStarted()
        down(b, capturing = true)
        up(b, capturing = true)
        gate.captureEnded()
        assertEquals(Verdict.PASS, down(b, capturing = false))
    }

    @Test
    fun `reset forgets held keys`() {
        down(a, capturing = false)
        gate.reset()
        gate.captureStarted()
        assertEquals(Verdict.DELIVER, down(a, capturing = true, repeat = 0))
    }

    @Test
    fun `repeats of a key held through the end of a capture are swallowed`() {
        gate.captureStarted()
        down(b, capturing = true)
        gate.captureEnded()
        assertEquals(Verdict.SWALLOW, down(b, capturing = false, repeat = 1))
        assertEquals(Verdict.SWALLOW, up(b, capturing = false))
        assertEquals(Verdict.PASS, down(b, capturing = false, repeat = 1))
    }

    @Test
    fun `a fresh press after the capture is normal again`() {
        gate.captureStarted()
        down(b, capturing = true)
        gate.captureEnded()
        assertEquals(Verdict.PASS, down(b, capturing = false))
        assertEquals(Verdict.PASS, up(b, capturing = false))
    }

    @Test
    fun `only fallback d-pad keys count as synthesized`() {
        assertEquals(true, CaptureKeyGate.isSynthesizedDpad(21, 0x400))
        assertEquals(false, CaptureKeyGate.isSynthesizedDpad(21, 0))
        assertEquals(false, CaptureKeyGate.isSynthesizedDpad(96, 0x400))
    }
}
