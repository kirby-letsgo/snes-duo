package com.kirbyletsgo.snesduo.settings

import com.kirbyletsgo.snesduo.library.db.PackConsentEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsentStoreTest {
    private val dao = FakeConsentDao()
    private val store = ConsentStore(dao) { 99L }

    @Test fun `answers are stored with the fingerprint and time, and can be forgotten`() = runTest {
        assertNull(store.observe(1, "p", "f1").first())
        store.answer(1, "p", "f1", allowed = true)
        assertEquals(true, store.observe(1, "p", "f1").first())
        assertEquals(listOf(PackConsentEntity(1, "p", "f1", true, 99L)), store.observeForGame(1).first())
        store.answer(1, "p", "f1", allowed = false)
        assertEquals(false, store.observe(1, "p", "f1").first())
        store.forget(1, "p")
        assertNull(store.observe(1, "p", "f1").first())
    }

    @Test fun `an answer given for other pack files doesn't count`() = runTest {
        store.answer(1, "p", "f1", allowed = true)
        assertNull(store.observe(1, "p", "f2").first())
        assertNull(store.observe(2, "p", "f1").first())
    }

    @Test fun `without a fingerprint no stored answer applies`() = runTest {
        store.answer(1, "p", "f1", allowed = true)
        assertNull(store.observe(1, "p", null).first())
    }

    @Test fun `rows say whether they still apply to the installed pack`() {
        val row = PackConsentEntity(1, "p", "f1", true, 5L)
        assertTrue(ConsentStore.stillApplies(row, "f1"))
        assertFalse(ConsentStore.stillApplies(row, "f2"))
        assertFalse(ConsentStore.stillApplies(row, null))
    }
}
