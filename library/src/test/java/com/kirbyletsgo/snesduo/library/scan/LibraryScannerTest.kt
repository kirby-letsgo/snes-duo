package com.kirbyletsgo.snesduo.library.scan

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.kirbyletsgo.snesduo.library.artwork.CoverDir
import com.kirbyletsgo.snesduo.library.db.CoverState
import com.kirbyletsgo.snesduo.library.db.LibraryDatabase
import com.kirbyletsgo.snesduo.library.db.RomFolderEntity
import com.kirbyletsgo.snesduo.library.rom.HeaderSpec
import com.kirbyletsgo.snesduo.library.rom.TestRoms
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryScannerTest {
    private lateinit var db: LibraryDatabase
    private val dao get() = db.library()
    private val source = FakeRomSource()
    private val scanner by lazy { LibraryScanner(dao, source) }

    @get:Rule val tmp = TemporaryFolder()

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LibraryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After fun close() = db.close()

    private suspend fun addFolder(uri: String) = dao.upsertFolder(RomFolderEntity(uri, uri, 1))

    private fun rom(title: String) = TestRoms.loRom(spec = HeaderSpec(title = title))

    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value

    private fun zipOf(name: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    @Test fun `new roms are added with header info`() = runTest {
        addFolder("f")
        val bytes = rom("CHRONO")
        source.put("f", "Chrono Trigger (USA).sfc", bytes)
        val summary = scanner.scanAll()
        assertEquals(1, summary.added)
        val game = dao.observeGames().first().single()
        assertEquals(crc(bytes), game.crc32)
        assertEquals("Chrono Trigger (USA)", game.title)
        assertEquals("CHRONO", game.headerTitle)
        assertEquals("USA", game.country)
        assertEquals("LOROM", game.mapMode)
        assertEquals(8192, game.sramBytes)
        assertEquals("f", game.folderUri)
    }

    @Test fun `zipped roms are found and headered roms hash without the header`() = runTest {
        addFolder("f")
        val bytes = rom("ZIPPED")
        source.put("f", "Zipped.zip", zipOf("Zipped.smc", ByteArray(512) + bytes))
        scanner.scanAll()
        assertEquals(crc(bytes), dao.observeGames().first().single().crc32)
    }

    @Test fun `unreadable files become scan errors`() = runTest {
        addFolder("f")
        source.put("f", "empty.zip", zipOf("readme.txt", ByteArray(3)))
        source.put("f", "tiny.sfc", ByteArray(1024))
        val summary = scanner.scanAll()
        assertEquals(2, summary.failed)
        val errors = dao.observeErrors().first().associate { it.fileName to it.message }
        assertEquals("No .sfc or .smc file in that zip", errors["empty.zip"])
        assertEquals("Too small to be a SNES ROM", errors["tiny.sfc"])
    }

    @Test fun `unchanged files are not read again`() = runTest {
        addFolder("f")
        source.put("f", "A.sfc", rom("A"))
        source.put("f", "bad.sfc", ByteArray(10))
        scanner.scanAll()
        source.opened.clear()
        val summary = scanner.scanAll()
        assertTrue(source.opened.isEmpty())
        assertEquals(0, summary.added + summary.updated + summary.failed)
    }

    @Test fun `changed files are read again`() = runTest {
        addFolder("f")
        source.put("f", "A.sfc", rom("FIRST"))
        scanner.scanAll()
        source.put("f", "A.sfc", rom("SECOND"), modified = 2L)
        val summary = scanner.scanAll()
        assertEquals(1, summary.updated)
        assertEquals("SECOND", dao.observeGames().first().single().headerTitle)
    }

    @Test fun `removed files leave the library`() = runTest {
        addFolder("f")
        source.put("f", "A.sfc", rom("A"))
        source.put("f", "bad.sfc", ByteArray(10))
        source.put("f", "Keep.sfc", rom("KEEP"))
        scanner.scanAll()
        source.remove("f", "A.sfc")
        source.remove("f", "bad.sfc")
        val summary = scanner.scanAll()
        assertEquals(1, summary.removed)
        assertEquals(listOf("Keep"), dao.observeGames().first().map { it.title })
        assertTrue(dao.observeErrors().first().isEmpty())
    }

    @Test fun `an unreachable folder keeps its games and is reported`() = runTest {
        addFolder("f")
        source.put("f", "A.sfc", rom("A"))
        scanner.scanAll()
        source.unreachable += "f"
        val summary = scanner.scanAll()
        assertEquals(listOf("f"), summary.unreachableFolders)
        assertEquals(1, dao.observeGames().first().size)
    }

    @Test fun `rescanning keeps cover info`() = runTest {
        addFolder("f")
        val bytes = rom("A")
        source.put("f", "A.sfc", bytes)
        scanner.scanAll()
        dao.upsertGame(dao.game(crc(bytes))!!.copy(coverPath = "/covers/a.webp", coverState = 1))
        source.put("f", "A.sfc", bytes, modified = 9L)
        scanner.scanAll()
        assertEquals("/covers/a.webp", dao.game(crc(bytes))!!.coverPath)
    }

    @Test fun `only scannable names are considered`() = runTest {
        addFolder("f")
        source.put("f", "notes.txt", ByteArray(10))
        source.put("f", "A.sfc", rom("A"))
        scanner.scanAll()
        assertEquals(listOf("f/A.sfc"), source.opened)
    }

    private fun opened() = source.opened.toList().also { source.opened.clear() }

    @Test fun `renaming a file in place keeps the game`() = runTest {
        addFolder("f")
        val bytes = rom("A")
        source.put("f", "Old.sfc", bytes)
        scanner.scanAll()
        source.remove("f", "Old.sfc")
        source.put("f", "New.sfc", bytes)
        scanner.scanAll()
        val game = dao.observeGames().first().single()
        assertEquals("New", game.title)
        assertEquals("f/New.sfc", game.fileUri)
    }

    @Test fun `a duplicate in one folder is recorded once and not read again`() = runTest {
        addFolder("f")
        val bytes = rom("A")
        source.put("f", "A.sfc", bytes)
        source.put("f", "B.sfc", bytes)
        val summary = scanner.scanAll()
        assertEquals(1, summary.added)
        assertEquals(1, summary.duplicates)
        assertEquals("f/A.sfc", dao.observeGames().first().single().fileUri)
        assertEquals("Duplicate of A.sfc", dao.observeErrors().first().single().message)
        opened()
        scanner.scanAll()
        assertTrue(source.opened.isEmpty())
    }

    @Test fun `a duplicate in another folder is recorded and the first row stays`() = runTest {
        addFolder("f")
        addFolder("g")
        val bytes = rom("A")
        source.put("f", "A.sfc", bytes)
        scanner.scanAll()
        source.put("g", "Z.sfc", bytes)
        scanner.scanAll()
        assertEquals("f/A.sfc", dao.observeGames().first().single().fileUri)
        assertEquals(listOf("g"), dao.observeErrors().first().map { it.folderUri })
    }

    @Test fun `deleting the primary copy hands the game to the duplicate`() = runTest {
        addFolder("f")
        val bytes = rom("A")
        source.put("f", "A.sfc", bytes)
        source.put("f", "B.sfc", bytes)
        scanner.scanAll()
        source.remove("f", "A.sfc")
        scanner.scanAll()
        assertEquals("f/B.sfc", dao.observeGames().first().single().fileUri)
        assertTrue(dao.observeErrors().first().isEmpty())
    }

    @Test fun `a crashing provider keeps its folder's games`() = runTest {
        addFolder("f")
        source.put("f", "A.sfc", rom("A"))
        scanner.scanAll()
        source.broken += "f"
        assertEquals(listOf("f"), scanner.scanAll().unreachableFolders)
        assertEquals(1, dao.observeGames().first().size)
    }

    @Test fun `a populated folder that suddenly lists nothing is unreachable`() = runTest {
        addFolder("f")
        source.put("f", "A.sfc", rom("A"))
        scanner.scanAll()
        source.remove("f", "A.sfc")
        assertEquals(listOf("f"), scanner.scanAll().unreachableFolders)
        assertEquals(1, dao.observeGames().first().size)
    }

    @Test fun `files with unknown modification time are always read again`() = runTest {
        addFolder("f")
        source.put("f", "A.sfc", rom("A"), modified = 0L)
        scanner.scanAll()
        opened()
        scanner.scanAll()
        assertEquals(listOf("f/A.sfc"), source.opened)
    }

    @Test fun `removing a folder through the scanner forgets its games`() = runTest {
        addFolder("f")
        source.put("f", "A.sfc", rom("A"))
        scanner.scanAll()
        scanner.removeFolder("f")
        scanner.scanAll()
        assertTrue(dao.observeGames().first().isEmpty())
    }

    @Test fun `deleting thousands of ids works`() = runTest {
        dao.deleteGames((1L..1200L).toList())
        dao.deleteErrors((1..1200).map { "u$it" })
    }

    @Test fun `renaming, zipping or moving a file keeps its cover`() = runTest {
        addFolder("f")
        addFolder("g")
        val bytes = rom("A")
        source.put("f", "Old.sfc", bytes)
        source.put("f", "Other.sfc", rom("B")) // so f isn't empty (an emptied folder counts as unreachable)
        scanner.scanAll()
        val cover = tmp.newFile("A-1.webp").path
        dao.setCover(crc(bytes), cover, CoverState.SET)
        source.remove("f", "Old.sfc")
        source.put("g", "New.zip", zipOf("New.sfc", bytes))
        scanner.scanAll()
        val game = dao.game(crc(bytes))!!
        assertEquals("g/New.zip", game.fileUri)
        assertEquals(cover, game.coverPath)
        assertEquals(CoverState.SET, game.coverState)
    }

    @Test fun `a moved file whose cover file went away mid-scan gets no cover`() = runTest {
        addFolder("f")
        val bytes = rom("A")
        source.put("f", "Old.sfc", bytes)
        source.put("f", "Other.sfc", rom("B"))
        scanner.scanAll()
        val cover = tmp.newFile("A-1.webp")
        dao.setCover(crc(bytes), cover.path, CoverState.SET)
        source.remove("f", "Old.sfc")
        source.put("f", "New.sfc", bytes)
        source.onOpen = { cover.delete() } // a cover change deleted it after the scan dropped the old row
        scanner.scanAll()
        val game = dao.game(crc(bytes))!!
        assertEquals(null, game.coverPath)
        assertEquals(CoverState.NONE, game.coverState)
    }

    @Test fun `a cover stored during a rescan is kept`() = runTest {
        addFolder("f")
        val bytes = rom("A")
        source.put("f", "A.sfc", bytes)
        scanner.scanAll()
        source.put("f", "A.sfc", bytes, modified = 9L)
        source.onOpen = { runBlocking { dao.setCover(crc(bytes), "/covers/new.webp", CoverState.SET) } }
        scanner.scanAll()
        val game = dao.game(crc(bytes))!!
        assertEquals("/covers/new.webp", game.coverPath)
        assertEquals(CoverState.SET, game.coverState)
        assertEquals(9L, game.lastModified)
    }

    @Test fun `a cover removed during a rescan stays removed`() = runTest {
        addFolder("f")
        val bytes = rom("A")
        source.put("f", "A.sfc", bytes)
        scanner.scanAll()
        dao.setCover(crc(bytes), "/covers/old.webp", CoverState.SET)
        source.put("f", "A.sfc", bytes, modified = 9L)
        source.onOpen = { runBlocking { dao.setCover(crc(bytes), null, CoverState.REMOVED) } }
        scanner.scanAll()
        val game = dao.game(crc(bytes))!!
        assertEquals(null, game.coverPath)
        assertEquals(CoverState.REMOVED, game.coverState)
    }

    @Test fun `covers of games that left the library are deleted after a scan`() = runTest {
        val dir = tmp.newFolder("covers")
        val sweeping = LibraryScanner(dao, source, CoverDir(dir))
        addFolder("f")
        val a = rom("A")
        val b = rom("B")
        source.put("f", "A.sfc", a)
        source.put("f", "B.sfc", b)
        sweeping.scanAll()
        val coverA = File(dir, "A-1.webp").apply { writeText("a") }
        val coverB = File(dir, "B-1.webp").apply { writeText("b") }
        dao.setCover(crc(a), coverA.path, CoverState.SET)
        dao.setCover(crc(b), coverB.path, CoverState.SET)
        source.remove("f", "B.sfc")
        sweeping.scanAll()
        assertTrue(coverA.exists())
        assertFalse(coverB.exists())
    }

    @Test fun `removing a folder deletes its games' covers`() = runTest {
        val dir = tmp.newFolder("covers")
        val sweeping = LibraryScanner(dao, source, CoverDir(dir))
        addFolder("f")
        addFolder("g")
        val a = rom("A")
        val b = rom("B")
        source.put("f", "A.sfc", a)
        source.put("g", "B.sfc", b)
        sweeping.scanAll()
        val coverA = File(dir, "A-1.webp").apply { writeText("a") }
        val coverB = File(dir, "B-1.webp").apply { writeText("b") }
        val stray = File(dir, ".B-2.webp.tmp").apply { writeText("x") }
        dao.setCover(crc(a), coverA.path, CoverState.SET)
        dao.setCover(crc(b), coverB.path, CoverState.SET)
        sweeping.removeFolder("g")
        assertTrue(coverA.exists())
        assertFalse(coverB.exists())
        assertFalse(stray.exists())
    }
}
