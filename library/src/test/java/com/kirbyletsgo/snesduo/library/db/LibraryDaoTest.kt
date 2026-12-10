package com.kirbyletsgo.snesduo.library.db

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryDaoTest {
    private lateinit var db: LibraryDatabase
    private val dao get() = db.library()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LibraryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After fun close() = db.close()

    private fun game(crc: Long, title: String, file: String = "f/$title.sfc", folder: String = "f") = GameEntity(
        crc32 = crc, title = title, headerTitle = title.uppercase(), country = "USA", video = "NTSC",
        mapMode = "LOROM", chip = null, sramBytes = 8192, battery = true, fileUri = file,
        fileName = "$title.sfc", folderUri = folder, sizeBytes = 0x8000, lastModified = 1L
    )

    @Test fun `games are listed by title ignoring case`() = runTest {
        dao.putGame(game(1, "zelda"))
        dao.putGame(game(2, "Axelay"))
        dao.putGame(game(3, "chrono"))
        assertEquals(listOf("Axelay", "chrono", "zelda"), dao.observeGames().first().map { it.title })
    }

    @Test fun `putting a game replaces whatever its file held before`() = runTest {
        dao.putError(ScanErrorEntity("f/a.sfc", "a.sfc", "f", "bad", 1, 1))
        dao.putGame(game(1, "Old", file = "f/a.sfc"))
        dao.putGame(game(2, "New", file = "f/a.sfc"))
        assertEquals(listOf(2L), dao.observeGames().first().map { it.crc32 })
        assertTrue(dao.observeErrors().first().isEmpty())
    }

    @Test fun `putting an existing game updates scanned columns and keeps the row's cover`() = runTest {
        dao.putGame(game(1, "A"))
        dao.setCover(1, null, CoverState.REMOVED)
        dao.putGame(game(1, "A2", file = "g/A2.sfc", folder = "g").copy(coverPath = "/stale.webp", coverState = 1))
        val row = dao.game(1)!!
        assertEquals("A2", row.title)
        assertEquals("g/A2.sfc", row.fileUri)
        assertNull(row.coverPath)
        assertEquals(CoverState.REMOVED, row.coverState)
        assertEquals(listOf<String>(), dao.coverPaths())
    }

    @Test fun `putting a new game takes its cover columns`() = runTest {
        dao.putGame(game(1, "A").copy(coverPath = "/a.webp", coverState = CoverState.SET))
        assertEquals("/a.webp", dao.game(1)!!.coverPath)
        assertEquals(listOf("/a.webp"), dao.coverPaths())
    }

    @Test fun `putting an error removes the game from that file`() = runTest {
        dao.putGame(game(1, "Gone", file = "f/a.sfc"))
        dao.putError(ScanErrorEntity("f/a.sfc", "a.sfc", "f", "unreadable", 1, 2))
        assertNull(dao.game(1))
        assertEquals("unreadable", dao.errorsInFolder("f").single().message)
    }

    @Test fun `removing a folder drops its games and errors only`() = runTest {
        dao.upsertFolder(RomFolderEntity("f", "Roms", 1))
        dao.upsertFolder(RomFolderEntity("g", "More", 2))
        dao.putGame(game(1, "A", folder = "f"))
        dao.putGame(game(2, "B", file = "g/B.sfc", folder = "g"))
        dao.putError(ScanErrorEntity("f/x.sfc", "x.sfc", "f", "bad", 1, 1))
        dao.removeFolder("f")
        assertEquals(listOf("g"), dao.folders().map { it.uri })
        assertEquals(listOf(2L), dao.observeGames().first().map { it.crc32 })
        assertTrue(dao.observeErrors().first().isEmpty())
    }

    @Test fun `delete games and errors by key`() = runTest {
        dao.putGame(game(1, "A"))
        dao.putGame(game(2, "B"))
        dao.putError(ScanErrorEntity("f/x.sfc", "x.sfc", "f", "bad", 1, 1))
        dao.deleteGames(listOf(1L))
        dao.deleteErrors(listOf("f/x.sfc"))
        assertEquals(listOf(2L), dao.gamesInFolder("f").map { it.crc32 })
        assertTrue(dao.errorsInFolder("f").isEmpty())
    }

    @Test fun `game settings default to absent and round-trip`() = runTest {
        val settings = db.gameSettings()
        assertNull(settings.get(7))
        settings.upsert(GameSettingsEntity(crc32 = 7, aspect = "STRETCH", integerScale = true))
        assertEquals(GameSettingsEntity(7, "STRETCH", true), settings.get(7))
        assertEquals(GameSettingsEntity(7, "STRETCH", true), settings.observe(7).first())
    }

    @Test fun `cover state and the games Scrape library looks at`() = runTest {
        dao.putGame(game(1, "b"))
        dao.putGame(game(2, "a"))
        dao.putGame(game(3, "c"))
        dao.putGame(game(4, "d"))
        dao.setCover(1, "/covers/00000001-5.webp", CoverState.SET)
        dao.setCover(3, null, CoverState.REMOVED)
        dao.setCover(4, null, CoverState.NOT_FOUND)
        assertEquals(listOf(2L, 4L), dao.gamesToScrape().map { it.crc32 }) // NONE and NOT_FOUND, by title
        val one = dao.observeGame(1).first()!!
        assertEquals("/covers/00000001-5.webp", one.coverPath)
        assertEquals(CoverState.SET, one.coverState)
        assertNull(dao.observeGame(99).first())
    }
}
