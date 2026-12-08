package com.kirbyletsgo.snesduo.artwork

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.kirbyletsgo.snesduo.library.db.CoverState
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.LibraryDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CoversTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: LibraryDatabase
    private val dao get() = db.library()
    private var now = 100L
    private val covers by lazy { Covers(File(tmp.root, "covers"), dao) { now++ } }

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LibraryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        runBlocking {
            dao.putGame(testGame(1, "A", "A.sfc"))
            dao.putGame(testGame(2, "B", "B.sfc"))
        }
    }

    @After fun close() = db.close()

    @Test fun `a stored cover is a new file each time, and the old one goes`() = runBlocking {
        val first = covers.store(1, byteArrayOf(1))
        val second = covers.store(1, byteArrayOf(2))
        assertNotEquals(first, second)
        assertFalse(File(first).exists())
        assertArrayEquals(byteArrayOf(2), File(second).readBytes())
        assertTrue(File(second).name.startsWith("00000001-"))
        val game = dao.game(1)!!
        assertEquals(second, game.coverPath)
        assertEquals(CoverState.SET, game.coverState)
    }

    @Test fun `two covers stored in the same millisecond get different files`() = runBlocking {
        val sameTime = Covers(File(tmp.root, "covers"), dao) { 7L }
        val first = sameTime.store(2, byteArrayOf(1))
        val second = sameTime.store(2, byteArrayOf(2))
        assertNotEquals(first, second)
        assertArrayEquals(byteArrayOf(2), File(dao.game(2)!!.coverPath!!).readBytes())
        assertFalse(File(first).exists())
    }

    @Test fun `remove, reset and not found`() = runBlocking {
        val path = covers.store(1, byteArrayOf(1))
        val other = covers.store(2, byteArrayOf(2))
        covers.remove(1)
        assertFalse(File(path).exists())
        assertTrue(File(other).exists())
        assertNull(dao.game(1)!!.coverPath)
        assertEquals(CoverState.REMOVED, dao.game(1)!!.coverState)
        covers.reset(1)
        assertEquals(CoverState.NONE, dao.game(1)!!.coverState)
        assertTrue(covers.notFound(1))
        assertEquals(CoverState.NOT_FOUND, dao.game(1)!!.coverState)
    }

    @Test fun `scrape writes land only while the game still waits for a cover`() = runBlocking {
        assertTrue(covers.storeIfWaiting(1, byteArrayOf(1)) != null) // NONE
        val picked = covers.store(2, byteArrayOf(2))
        assertNull(covers.storeIfWaiting(2, byteArrayOf(3))) // SET by the player
        assertFalse(covers.notFound(2))
        assertEquals(picked, dao.game(2)!!.coverPath)
        assertEquals(listOf(File(picked).name), File(tmp.root, "covers").list()!!.filter { it.startsWith("00000002-") })
        covers.remove(1)
        assertNull(covers.storeIfWaiting(1, byteArrayOf(4))) // REMOVED
        assertFalse(covers.notFound(1))
        assertEquals(CoverState.REMOVED, dao.game(1)!!.coverState)
        covers.reset(1)
        assertTrue(covers.notFound(1))
        assertTrue(covers.storeIfWaiting(1, byteArrayOf(5)) != null) // NOT_FOUND still waits (artwork folder)
    }
}

/** A game row for the artwork tests. */
fun testGame(crc: Long, title: String, fileName: String, country: String = "USA") = GameEntity(
    crc32 = crc, title = title, headerTitle = title.uppercase(), country = country, video = "NTSC",
    mapMode = "LOROM", chip = null, sramBytes = 0, battery = false, fileUri = "roms/$fileName",
    fileName = fileName, folderUri = "roms", sizeBytes = 1, lastModified = 1
)
