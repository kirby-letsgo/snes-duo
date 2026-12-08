package com.kirbyletsgo.snesduo.artwork

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.kirbyletsgo.snesduo.library.artwork.HttpReply
import com.kirbyletsgo.snesduo.library.artwork.ScreenScraperClient
import com.kirbyletsgo.snesduo.library.artwork.SsDevCredentials
import com.kirbyletsgo.snesduo.library.artwork.SsFailure
import com.kirbyletsgo.snesduo.library.db.CoverState
import com.kirbyletsgo.snesduo.library.db.LibraryDatabase
import java.io.File
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.zip.CRC32
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class LibraryScrapeTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: LibraryDatabase
    private val dao get() = db.library()
    private val roms = MapRomSource()
    private val artwork = MapArtworkSource()
    private val http = ScriptedHttp()
    private var folderUri: String? = null
    private val rom = ByteArray(0x8000) { (it % 251).toByte() }
    private val box = "https://neoclone.screenscraper.fr/api2/mediaJeu.php?media=box-2D(us)"
    private val covers by lazy { Covers(File(tmp.root, "covers"), dao) }
    private val client by lazy {
        ScreenScraperClient(http, SsDevCredentials.of("dev", "devpw", "SNESDuo")!!, { null }, { 0L }, {})
    }

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LibraryDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After fun close() = db.close()

    /** Encoding is CoverImagesTest's job: here any non-empty bytes are "an image". */
    private fun finder(screenScraper: Boolean = true) = CoverFinder(
        roms,
        artwork,
        { folderUri },
        client.takeIf { screenScraper },
        covers,
        encode = { it.takeIf { b -> b.isNotEmpty() } }
    )

    private fun scrape(finder: CoverFinder = finder()) =
        LibraryScrape(dao, finder, covers, CoroutineScope(SupervisorJob()))

    private fun run(scrape: LibraryScrape = scrape()) = runBlocking {
        scrape.start()
        scrape.join()
        scrape.progress.value
    }

    private fun addGame(crc: Long, fileName: String, bytes: ByteArray) = runBlocking {
        roms.files["roms/$fileName"] = bytes
        dao.putGame(testGame(crc, fileName.substringBeforeLast('.'), fileName))
    }

    private fun state(crc: Long) = runBlocking { dao.game(crc)!!.coverState }

    private fun coverBytes(crc: Long) = runBlocking { File(dao.game(crc)!!.coverPath!!).readBytes() }

    private fun params(url: String) = url.substringAfter('?').split('&').associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    @Test fun `a zipped rom matches the artwork folder by the rom inside the zip`() {
        folderUri = "art"
        artwork.put("Named_Boxarts/Chrono Trigger (USA).png", byteArrayOf(1, 2, 3))
        addGame(1, "ct.zip", zipOf("Chrono Trigger (USA).sfc", rom))
        val progress = run()
        assertEquals(1, progress.found)
        assertEquals(CoverState.SET, state(1))
        assertArrayEquals(byteArrayOf(1, 2, 3), coverBytes(1))
        assertTrue(http.urls.isEmpty())
    }

    @Test fun `a zipped rom matches the artwork folder by the zip's own name`() {
        folderUri = "art"
        artwork.put("covers/Chrono Trigger (USA).jpg", byteArrayOf(4))
        addGame(1, "Chrono Trigger (USA).zip", zipOf("ct.sfc", rom))
        run()
        assertArrayEquals(byteArrayOf(4), coverBytes(1))
    }

    @Test fun `ScreenScraper is sent the rom inside the zip, headerless, never the zip`() {
        val headered = ByteArray(512) + rom
        val zip = zipOf("Chrono Trigger (USA).sfc", headered)
        addGame(1, "ct.zip", zip)
        http.replies += jeuInfos(box)
        http.replies += HttpReply(200, byteArrayOf(9, 9))
        assertEquals(1, run().found)
        assertArrayEquals(byteArrayOf(9, 9), coverBytes(1))
        val p = params(http.urls[0])
        assertEquals("Chrono Trigger (USA).sfc", p["romnom"])
        assertEquals(rom.size.toString(), p["romtaille"]) // headerless, like crc and md5
        assertEquals("%08X".format(CRC32().apply { update(rom) }.value), p["crc"])
        val md5 = MessageDigest.getInstance("MD5").digest(rom).joinToString("") { "%02x".format(it) }
        assertEquals(md5, p["md5"])
        assertFalse(p.values.contains("ct.zip"))
        assertFalse(p.values.contains(zip.size.toString()))
        assertEquals(box, http.urls[1])
    }

    @Test fun `games with a cover or a removed cover are skipped, and a known miss without a folder`() {
        listOf(1L, 2L, 3L, 4L).forEach { addGame(it, "g$it.sfc", rom) }
        runBlocking {
            covers.store(1, byteArrayOf(1))
            covers.remove(2)
            covers.notFound(3)
        }
        val progress = run()
        assertEquals(1, progress.total)
        assertEquals(1, http.urls.size)
        assertEquals("g4.sfc", params(http.urls.single())["romnom"])
    }

    @Test fun `a ScreenScraper miss is remembered so the next run spends no quota on it`() {
        addGame(1, "hack.sfc", rom)
        assertEquals(1, run().notFound)
        assertEquals(CoverState.NOT_FOUND, state(1))
        assertEquals(0, run().total)
        assertEquals(1, http.urls.size)
    }

    @Test fun `a game ScreenScraper has nothing for is still matched in the artwork folder`() {
        addGame(1, "hack.sfc", rom)
        runBlocking { covers.notFound(1) }
        assertEquals(0, run().total) // no folder: nothing to try, and no request
        folderUri = "art"
        artwork.put("hack.png", byteArrayOf(5))
        val progress = run()
        assertEquals(1, progress.found)
        assertEquals(CoverState.SET, state(1))
        assertTrue(http.urls.isEmpty())
    }

    @Test fun `a cover that can't be saved fails that game, not the run`() {
        folderUri = "art"
        artwork.put("a.png", byteArrayOf(1))
        artwork.put("b.png", byteArrayOf(2))
        addGame(1, "a.sfc", rom)
        addGame(2, "b.sfc", rom)
        val blocked = File(tmp.root, "blocked").apply { writeText("a file, not a folder") }
        val broken = Covers(blocked, dao)
        val finder = CoverFinder(roms, artwork, { folderUri }, null, broken, encode = { it })
        val progress = run(LibraryScrape(dao, finder, broken, CoroutineScope(SupervisorJob())))
        assertEquals(2, progress.failed)
        assertEquals(2, progress.done)
        assertFalse(progress.running)
    }

    @Test fun `an artwork folder whose provider throws ends the run with a reason`() {
        folderUri = "art"
        artwork.failure = IllegalStateException("provider crashed")
        addGame(1, "a.sfc", rom)
        val progress = run()
        assertEquals(CoverFinder.FOLDER_UNREADABLE, progress.stopReason)
        assertEquals(0, progress.done)
        assertFalse(progress.running)
        assertTrue(http.urls.isEmpty())
        assertEquals(CoverState.NONE, state(1))
    }

    @Test fun `an artwork-folder miss alone is not remembered`() {
        folderUri = "art"
        addGame(1, "a.sfc", rom)
        run(scrape(finder(screenScraper = false)))
        assertEquals(CoverState.NONE, state(1))
    }

    @Test fun `the quota stops the run and leaves the rest for next time`() {
        addGame(1, "a.sfc", rom)
        addGame(2, "b.sfc", rom)
        http.replies += HttpReply(430, ByteArray(0))
        val progress = run()
        assertEquals(SsFailure.QUOTA.message, progress.stopReason)
        assertEquals(1, http.urls.size)
        assertEquals(CoverState.NONE, state(1))
        assertEquals(CoverState.NONE, state(2))
        assertFalse(progress.running)
    }

    @Test fun `an unreadable rom is counted and the run goes on`() {
        runBlocking { dao.putGame(testGame(1, "gone", "gone.sfc")) }
        addGame(2, "b.sfc", rom)
        val progress = run()
        assertEquals(2, progress.done)
        assertEquals(1, progress.failed)
        assertEquals(1, progress.notFound)
    }

    @Test fun `cancelling stops after the current game`() {
        addGame(1, "a.sfc", rom)
        addGame(2, "b.sfc", rom)
        val scrape = scrape()
        http.onRequest = { scrape.cancel() }
        val progress = run(scrape)
        assertTrue(progress.cancelled)
        assertFalse(progress.running)
        assertEquals(1, http.urls.size)
        assertEquals(CoverState.NONE, state(2))
    }

    /** Runs [change] once, from inside the scrape's first ScreenScraper request (as the Cover page would). */
    private fun duringFirstRequest(change: suspend () -> Unit) {
        var done = false
        http.onRequest = {
            if (!done) {
                done = true
                runBlocking { change() }
            }
        }
    }

    private fun coverFiles() = File(tmp.root, "covers").listFiles().orEmpty().map { it.name }

    @Test fun `a cover removed on the Cover page during a run stays removed`() {
        addGame(1, "a.sfc", rom)
        http.replies += jeuInfos(box)
        http.replies += HttpReply(200, byteArrayOf(9))
        duringFirstRequest { covers.remove(1) }
        assertEquals(1, run().done)
        assertEquals(CoverState.REMOVED, state(1))
        assertEquals(null, runBlocking { dao.game(1)!!.coverPath })
        assertTrue(coverFiles().isEmpty()) // the scrape's file was deleted, not left behind
    }

    @Test fun `a removal during a run isn't turned into not found`() {
        addGame(1, "hack.sfc", rom) // ScreenScraper answers 404
        duringFirstRequest { covers.remove(1) }
        assertEquals(0, run().notFound)
        assertEquals(CoverState.REMOVED, state(1))
    }

    @Test fun `a cover picked on the Cover page during a run is kept`() {
        addGame(1, "a.sfc", rom)
        http.replies += jeuInfos(box)
        http.replies += HttpReply(200, byteArrayOf(9))
        duringFirstRequest { covers.store(1, byteArrayOf(7)) }
        val progress = run()
        assertEquals(0, progress.found)
        assertEquals(CoverState.SET, state(1))
        assertArrayEquals(byteArrayOf(7), coverBytes(1))
        assertEquals(1, coverFiles().size)
    }

    @Test fun `a cover picked during a run isn't wiped by a ScreenScraper miss`() {
        addGame(1, "hack.sfc", rom) // ScreenScraper answers 404
        duringFirstRequest { covers.store(1, byteArrayOf(7)) }
        run()
        assertEquals(CoverState.SET, state(1))
        assertArrayEquals(byteArrayOf(7), coverBytes(1))
    }

    @Test fun `an artwork folder that can't be read stops the run with a reason, not silently`() {
        folderUri = "art"
        addGame(1, "a.sfc", rom)
        addGame(2, "b.sfc", rom)
        runBlocking { covers.notFound(2) }
        for (failure in listOf(SecurityException("grant revoked"), java.io.IOException("card removed"))) {
            artwork.failure = failure
            val progress = run()
            assertEquals(CoverFinder.FOLDER_UNREADABLE, progress.stopReason)
            assertEquals(0, progress.done)
            assertTrue(http.urls.isEmpty())
            assertEquals(CoverState.NONE, state(1))
            assertEquals(CoverState.NOT_FOUND, state(2))
        }
        assertEquals(
            CoverOutcome.Failed(CoverFinder.FOLDER_UNREADABLE),
            runBlocking { finder().fromFolderOnly(dao.game(1)!!) }
        )
    }

    @Test fun `a cover picked while the rom is being read spends no ScreenScraper quota`() {
        addGame(1, "a.sfc", rom)
        http.replies += jeuInfos(box)
        http.replies += HttpReply(200, byteArrayOf(9))
        roms.onOpen = { runBlocking { covers.store(1, byteArrayOf(7)) } }
        val progress = run()
        assertTrue(http.urls.isEmpty())
        assertEquals(1, progress.done)
        assertEquals(0, progress.found)
        assertArrayEquals(byteArrayOf(7), coverBytes(1))
    }
}
