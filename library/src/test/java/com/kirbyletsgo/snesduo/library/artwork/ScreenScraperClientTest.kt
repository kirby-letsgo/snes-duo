package com.kirbyletsgo.snesduo.library.artwork

import com.kirbyletsgo.snesduo.library.rom.RomIdentities
import com.kirbyletsgo.snesduo.library.rom.TestRoms
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenScraperClientTest {
    private class FakeHttp : ScraperHttp {
        val urls = mutableListOf<String>()
        val replies = ArrayDeque<Any>()

        override fun get(url: String, maxBytes: Int): HttpReply {
            urls += url
            return when (val next = replies.removeFirstOrNull()) {
                is HttpReply -> next
                is IOException -> throw next
                else -> HttpReply(404, ByteArray(0))
            }
        }
    }

    private val http = FakeHttp()
    private var now = 0L
    private val slept = mutableListOf<Long>()
    private var user: SsUser? = null
    private val dev = SsDevCredentials.of("devname", "devsecret", "SNESDuo")!!
    private val client = ScreenScraperClient(http, dev, { user }, clock = { now }, sleep = {
        slept += it
        now += it
    })

    private val rom = ByteArray(512) + TestRoms.loRom(0x10000)
    private val zip = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("Test Quest (USA).sfc"))
            z.write(rom)
            z.closeEntry()
        }
    }.toByteArray()
    private val zipped = RomIdentities.read(ByteArrayInputStream(zip), "tq.zip")

    private fun ok(json: String = """{"response":{"jeu":{"id":"1"}}}""") = HttpReply(200, json.toByteArray())

    private fun params(url: String): Map<String, String> = url.substringAfter('?').split('&').associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    @Test fun `a zipped rom is looked up by the rom inside, never the zip`() = runTest {
        http.replies += ok()
        assertTrue(client.gameInfo(zipped) is SsResult.Ok)
        val url = http.urls.single()
        assertTrue(url.startsWith("https://api.screenscraper.fr/api2/jeuInfos.php?"))
        val p = params(url)
        assertEquals("Test Quest (USA).sfc", p["romnom"])
        assertEquals((rom.size - 512).toString(), p["romtaille"]) // headerless, like crc and md5
        assertEquals(zipped.crcHex, p["crc"])
        assertEquals(zipped.md5, p["md5"])
        assertEquals("4", p["systemeid"])
        assertEquals("rom", p["romtype"])
        assertEquals("SNESDuo", p["softname"])
        assertEquals("json", p["output"])
        assertFalse(p.values.contains("tq.zip"))
        assertFalse(p["romtaille"] == zip.size.toString())
        assertNull(p["ssid"])
    }

    @Test fun `a very long rom name is cut`() = runTest {
        val long = zipped.copy(romName = "x".repeat(300) + ".sfc")
        http.replies += ok()
        client.gameInfo(long)
        assertEquals(ScreenScraperClient.MAX_ROMNOM_CHARS, params(http.urls.single())["romnom"]!!.length)
    }

    @Test fun `a login is sent when there is one`() = runTest {
        user = SsUser("tester", "pw word")
        http.replies += ok()
        client.gameInfo(zipped)
        val p = params(http.urls.single())
        assertEquals("tester", p["ssid"])
        assertEquals("pw word", p["sspassword"])
        assertFalse(http.urls.single().contains(' '))
    }

    @Test fun `404 is not found`() = runTest {
        assertEquals(SsResult.NotFound, client.gameInfo(zipped))
    }

    @Test fun `429 backs off and retries, then gives up`() = runTest {
        http.replies += HttpReply(429, ByteArray(0))
        http.replies += HttpReply(429, ByteArray(0))
        http.replies += ok()
        assertTrue(client.gameInfo(zipped) is SsResult.Ok)
        assertEquals(listOf(2_000L, 4_000L), slept)
        repeat(4) { http.replies += HttpReply(429, ByteArray(0)) }
        assertEquals(SsResult.Failed(SsFailure.SLOW_DOWN), client.gameInfo(zipped))
        assertEquals(3 + 4, http.urls.size)
    }

    @Test fun `430 stops further requests`() = runTest {
        http.replies += HttpReply(430, ByteArray(0))
        assertEquals(SsResult.Failed(SsFailure.QUOTA), client.gameInfo(zipped))
        assertEquals(SsResult.Failed(SsFailure.QUOTA), client.search("Test"))
        assertEquals(1, http.urls.size)
    }

    @Test fun `a used-up quota in a reply stops the next request before it is sent`() = runTest {
        http.replies += ok(
            """{"response":{"ssuser":{"requeststoday":"100","maxrequestsperday":"100"},"jeu":{"id":"1"}}}"""
        )
        assertTrue(client.gameInfo(zipped) is SsResult.Ok)
        assertEquals(SsResult.Failed(SsFailure.QUOTA), client.gameInfo(zipped))
        assertEquals(1, http.urls.size)
    }

    @Test fun `requests are spaced by a second, or by the per-minute quota`() = runTest {
        http.replies += ok()
        http.replies += ok("""{"response":{"ssuser":{"maxrequestspermin":"20"},"jeu":{"id":"1"}}}""")
        http.replies += ok()
        client.gameInfo(zipped)
        client.gameInfo(zipped)
        client.gameInfo(zipped)
        assertEquals(listOf(1_000L, 3_000L), slept)
    }

    @Test fun `other refusals map to their reasons`() = runTest {
        val codes = mapOf(
            401 to SsFailure.MEMBERS_ONLY,
            403 to SsFailure.DEV_REFUSED,
            423 to SsFailure.CLOSED,
            426 to SsFailure.APP_REFUSED,
            400 to SsFailure.BAD_REPLY,
            302 to SsFailure.BAD_REPLY,
            503 to SsFailure.OFFLINE
        )
        for ((code, reason) in codes) {
            http.replies += HttpReply(code, ByteArray(0))
            assertEquals(SsResult.Failed(reason), client.gameInfo(zipped))
        }
        http.replies += IOException("no route")
        assertEquals(SsResult.Failed(SsFailure.OFFLINE), client.gameInfo(zipped))
    }

    @Test fun `only https screenscraper media is downloaded`() = runTest {
        fun media(url: String) = SsMedia("box-2D", "us", url, "png")
        val refused = SsResult.Failed(SsFailure.BAD_REPLY)
        assertEquals(refused, client.download(media("http://neoclone.screenscraper.fr/x")))
        assertEquals(refused, client.download(media("https://evil.example/x")))
        assertEquals(refused, client.download(media("https://screenscraper.fr.evil.example/x")))
        assertTrue(http.urls.isEmpty())
        http.replies += HttpReply(200, byteArrayOf(1, 2))
        assertTrue(client.download(media("https://neoclone.screenscraper.fr/api2/mediaJeu.php?x=1")) is SsResult.Ok)
        http.replies += HttpReply(200, ByteArray(0), tooBig = true)
        assertEquals(SsResult.Failed(SsFailure.BAD_REPLY), client.download(media("https://screenscraper.fr/m")))
    }

    @Test fun `a login is checked against the user ScreenScraper reports`() = runTest {
        http.replies += ok("""{"response":{"ssuser":{"id":"Tester","maxrequestsperday":"20000"}}}""")
        assertTrue(client.checkLogin(SsUser("tester", "pw")) is SsResult.Ok)
        http.replies += ok("""{"response":{"ssuser":{"id":"someone"}}}""")
        assertEquals(SsResult.Failed(SsFailure.LOGIN), client.checkLogin(SsUser("tester", "pw")))
    }

    @Test fun `a cancelled caller stops at once, in a backoff or queued, and frees the client`() = runTest {
        val timed = ScreenScraperClient(http, dev, { null }, clock = { currentTime }) // real delay, virtual time
        repeat(4) { http.replies += HttpReply(429, ByteArray(0)) }
        val backingOff = launch { timed.gameInfo(zipped) }
        val queued = launch { timed.search("Test") }
        advanceTimeBy(500)
        assertEquals(1, http.urls.size)
        queued.cancel()
        queued.join()
        assertTrue(backingOff.isActive)
        backingOff.cancel()
        backingOff.join()
        assertEquals(500L, currentTime)
        http.replies.clear()
        http.replies += ok()
        assertTrue(timed.gameInfo(zipped) is SsResult.Ok)
        assertEquals(2, http.urls.size)
        assertEquals(1_000L, currentTime) // paced a second after the first request, no backoff left
    }

    @Test fun `credentials never show in toString`() = runTest {
        assertNull(SsDevCredentials.of(" ", "x", "SNESDuo"))
        assertNull(SsDevCredentials.of("x", "", "SNESDuo"))
        assertFalse(dev.toString().contains("devsecret"))
        assertFalse(SsUser("tester", "pw word").toString().contains("pw word"))
    }
}
