package com.kirbyletsgo.snesduo.player.companion

import com.kirbyletsgo.snesduo.companion.runtime.WriteDecision
import com.kirbyletsgo.snesduo.companion.runtime.WritePolicy
import com.kirbyletsgo.snesduo.library.db.PackConsentEntity
import com.kirbyletsgo.snesduo.settings.ConsentStore
import com.kirbyletsgo.snesduo.settings.FakeConsentDao
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class) // android.util.Log
class PackWriteAccessTest {
    private val dao = FakeConsentDao()
    private val store = ConsentStore(dao) { 7L }
    private val setting = MutableStateFlow(true)
    private val hardcore = MutableStateFlow(false)

    private fun access(fingerprint: String? = "f1", canWrite: Boolean = true) =
        PackWriteAccess(WriteTarget(1L, "p", fingerprint, canWrite), setting, store, hardcore)

    @Test fun `a pack that doesn't ask is refused without looking further`() = runTest {
        assertEquals(WriteDecision.Denied(WritePolicy.NO_PERMISSION), access(canWrite = false).decisions.first())
    }

    @Test fun `unanswered asks, and the answer is stored for these pack files`() = runTest {
        val a = access()
        assertEquals(WriteDecision.Ask, a.decisions.first())
        a.answer(true)
        assertEquals(WriteDecision.Allowed, a.decisions.first())
        assertEquals(listOf(PackConsentEntity(1L, "p", "f1", true, 7L)), dao.rows.value.values.toList())
        a.answer(false)
        assertEquals(WriteDecision.Denied(WritePolicy.NOT_ALLOWED), a.decisions.first())
    }

    @Test fun `an answer given for other pack files asks again`() = runTest {
        store.answer(1L, "p", "old", allowed = true)
        assertEquals(WriteDecision.Ask, access().decisions.first())
    }

    @Test fun `revoking asks again`() = runTest {
        val a = access()
        a.answer(true)
        store.forget(1L, "p")
        assertEquals(WriteDecision.Ask, a.decisions.first())
    }

    @Test fun `without a fingerprint nothing stored applies and the answer lasts only for this game`() = runTest {
        store.answer(1L, "p", "f1", allowed = true)
        val a = access(fingerprint = null)
        assertEquals(WriteDecision.Ask, a.decisions.first())
        a.answer(true)
        assertEquals(WriteDecision.Allowed, a.decisions.first())
        assertEquals(listOf("f1"), dao.rows.value.values.map { it.fingerprint })
        assertEquals(WriteDecision.Ask, access(fingerprint = null).decisions.first())
    }

    @Test fun `an answer that can't be stored still counts for this game`() = runTest {
        dao.failWrites = true
        val a = access()
        a.answer(true)
        assertEquals(WriteDecision.Allowed, a.decisions.first())
        assertTrue(dao.rows.value.isEmpty())
    }

    @Test fun `the setting and hardcore apply live`() = runTest {
        val a = access()
        a.answer(true)
        setting.value = false
        assertEquals(WriteDecision.Denied(WritePolicy.SETTING_OFF), a.decisions.first())
        setting.value = true
        hardcore.value = true
        assertEquals(WriteDecision.Denied(WritePolicy.HARDCORE), a.decisions.first())
    }

    @Test fun `revoking in Game settings also forgets an answer kept only for this game`() = runTest {
        store.answer(1L, "p", "old", allowed = false) // listed in Game settings
        val noPrint = access(fingerprint = null)
        noPrint.answer(true)
        assertEquals(WriteDecision.Allowed, noPrint.decisions.first())
        store.forget(1L, "p")
        assertEquals(WriteDecision.Ask, noPrint.decisions.first())
    }

    @Test fun `revoking forgets an answer whose write failed`() = runTest {
        store.answer(1L, "p", "old", allowed = true)
        dao.failWrites = true
        val a = access()
        a.answer(false)
        assertEquals(WriteDecision.Denied(WritePolicy.NOT_ALLOWED), a.decisions.first())
        store.forget(1L, "p")
        assertEquals(WriteDecision.Ask, a.decisions.first())
    }
}
