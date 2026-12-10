package com.kirbyletsgo.snesduo.library.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenScraperJsonTest {
    private fun fixture(name: String) = javaClass.getResourceAsStream("/screenscraper/$name")!!.readBytes()

    private val found = ScreenScraperJson.game(fixture("jeuInfos-found.json"))!!

    @Test fun `a game, its names and its medias`() {
        assertEquals("90001", found.id)
        assertEquals("Test Quest", found.names["ss"])
        assertEquals(5, found.medias.size) // the media without a url is dropped
        assertFalse(found.medias.toString().contains("devid"))
    }

    @Test fun `the box follows the header's region, then the fallback chain`() {
        fun box(country: String, game: SsGame = found) =
            ScreenScraperRegions.pickBox(game.medias, ScreenScraperRegions.chain(country))?.region
        assertEquals("us", box("USA"))
        assertEquals("eu", box("EUR"))
        assertEquals("eu", box("NOE")) // de, then eu
        assertEquals("jp", box("JPN"))
        assertEquals("us", box("Unknown"))
        val world = ScreenScraperJson.game(fixture("jeuInfos-world-only.json"))!!
        assertEquals(2, world.medias.size) // the media with a JSON-null url is dropped, not fetched from "null"
        assertEquals("wor", box("JPN", world))
        assertNull(ScreenScraperRegions.pickBox(emptyList(), ScreenScraperRegions.chain("USA")))
    }

    @Test fun `region chains`() {
        assertEquals(listOf("us", "wor", "eu", "jp", "ss"), ScreenScraperRegions.chain("USA"))
        assertEquals(listOf("jp", "wor", "us", "eu", "ss"), ScreenScraperRegions.chain("JPN"))
        assertEquals(listOf("fr", "eu", "wor", "us", "jp", "ss"), ScreenScraperRegions.chain("FRA"))
        assertEquals(listOf("us", "eu", "jp", "wor", "ss"), ScreenScraperRegions.chain("Unknown"))
    }

    @Test fun `names follow the chain`() {
        assertEquals("Test Quest USA", ScreenScraperRegions.name(found, ScreenScraperRegions.chain("USA")))
        assertEquals("Tesuto Kuesuto", ScreenScraperRegions.name(found, ScreenScraperRegions.chain("JPN")))
    }

    @Test fun `search results skip empty entries`() {
        val games = ScreenScraperJson.search(fixture("jeuRecherche.json"))
        assertEquals(listOf("90001", "90003"), games.map { it.id })
    }

    @Test fun `search results with a repeated id keep the first`() {
        val body = """{"response":{"jeux":[
            {"id":"7","noms":[{"region":"us","text":"First"}]},
            {"id":"8","noms":[{"region":"us","text":"Other"}]},
            {"id":"7","noms":[{"region":"us","text":"Again"}]}
        ]}}"""
        val games = ScreenScraperJson.search(body.toByteArray())
        assertEquals(listOf("7", "8"), games.map { it.id })
        assertEquals("First", games.first().names["us"])
    }

    @Test fun `the quota, numbers given as strings`() {
        val quota = ScreenScraperJson.quota(fixture("jeuInfos-found.json"))!!
        assertEquals(SsQuota(41, 20000, 20, 2, 2000), quota)
        assertFalse(quota.exhausted)
        assertTrue(SsQuota(20000, 20000, 20, 0, 2000).exhausted)
        assertTrue(SsQuota(5, 20000, 20, 2000, 2000).exhausted)
        assertEquals("tester", ScreenScraperJson.userId(fixture("jeuInfos-found.json")))
    }

    @Test fun `junk is no answer`() {
        assertNull(ScreenScraperJson.game("Erreur : Rom/Iso/Dossier non trouvée !".toByteArray()))
        assertNull(ScreenScraperJson.quota("{}".toByteArray()))
        assertEquals(emptyList<SsGame>(), ScreenScraperJson.search("[".toByteArray()))
    }
}
