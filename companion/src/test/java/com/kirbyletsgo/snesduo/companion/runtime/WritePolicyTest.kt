package com.kirbyletsgo.snesduo.companion.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class WritePolicyTest {
    private fun decide(
        canWrite: Boolean = true,
        setting: Boolean = true,
        consent: Boolean? = true,
        hardcore: Boolean = false
    ) = WritePolicy.decide(canWrite, setting, consent, hardcore)

    @Test fun `all four conditions allow`() = assertEquals(WriteDecision.Allowed, decide())

    @Test fun `a pack without the permission never writes`() {
        assertEquals(WriteDecision.Denied(WritePolicy.NO_PERMISSION), decide(canWrite = false, consent = null))
        assertEquals(WriteDecision.Denied(WritePolicy.NO_PERMISSION), decide(canWrite = false, hardcore = true))
    }

    @Test fun `hardcore refuses even an allowed pack`() {
        assertEquals(WriteDecision.Denied(WritePolicy.HARDCORE), decide(hardcore = true))
        assertEquals(WriteDecision.Denied(WritePolicy.HARDCORE), decide(hardcore = true, consent = null))
    }

    @Test fun `the setting is off by default and refuses before asking`() {
        assertEquals(WriteDecision.Denied(WritePolicy.SETTING_OFF), decide(setting = false, consent = null))
        assertEquals(WriteDecision.Denied(WritePolicy.SETTING_OFF), decide(setting = false, consent = true))
    }

    @Test fun `no answer yet asks, a no refuses`() {
        assertEquals(WriteDecision.Ask, decide(consent = null))
        assertEquals(WriteDecision.Denied(WritePolicy.NOT_ALLOWED), decide(consent = false))
    }
}
