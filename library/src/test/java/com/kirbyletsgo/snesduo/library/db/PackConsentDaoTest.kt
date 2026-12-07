package com.kirbyletsgo.snesduo.library.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PackConsentDaoTest {
    private lateinit var db: LibraryDatabase
    private val dao get() = db.packConsent()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LibraryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After fun close() = db.close()

    @Test fun `answers are kept per game and pack`() = runTest {
        dao.upsert(PackConsentEntity(1, "a", "f1", allowed = true, decidedAt = 10))
        dao.upsert(PackConsentEntity(1, "b", "f1", allowed = false, decidedAt = 11))
        dao.upsert(PackConsentEntity(2, "a", "f1", allowed = false, decidedAt = 12))
        assertEquals(true, dao.get(1, "a")?.allowed)
        assertEquals(false, dao.get(2, "a")?.allowed)
        assertEquals(listOf("a", "b"), dao.observeForGame(1).first().map { it.packId })
        dao.upsert(PackConsentEntity(1, "a", "f2", allowed = false, decidedAt = 13))
        assertEquals(PackConsentEntity(1, "a", "f2", allowed = false, decidedAt = 13), dao.get(1, "a"))
        assertEquals("f2", dao.observe(1, "a").first()?.fingerprint)
        dao.delete(1, "a")
        assertNull(dao.get(1, "a"))
    }

    @Test fun `an answer only counts for the pack files it was given for`() {
        val answer = PackConsentEntity(1, "a", "f1", allowed = true, decidedAt = 10)
        assertTrue(answer.appliesTo("f1"))
        assertFalse(answer.appliesTo("f2"))
    }
}
