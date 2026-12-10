package com.kirbyletsgo.snesduo.ui.cover

import com.kirbyletsgo.snesduo.artwork.CoverOutcome
import com.kirbyletsgo.snesduo.artwork.testGame
import com.kirbyletsgo.snesduo.library.artwork.ScreenScraperRegions
import com.kirbyletsgo.snesduo.library.artwork.SsGame
import com.kirbyletsgo.snesduo.library.artwork.SsMedia
import com.kirbyletsgo.snesduo.library.db.CoverState
import org.junit.Assert.assertEquals
import org.junit.Test

class CoverTextsTest {
    private val plain = testGame(1, "A", "A.sfc")

    @Test fun `rows follow the setup and the state`() {
        assertEquals(emptyList<CoverRow>(), CoverTexts.rows(plain, CoverOptions(folder = false, screenScraper = false)))
        val folderOnly = CoverOptions(folder = true, screenScraper = false)
        assertEquals(listOf(CoverRow.FOLDER), CoverTexts.rows(plain, folderOnly))
        assertEquals(
            listOf(CoverRow.FOLDER, CoverRow.SCREENSCRAPER, CoverRow.SEARCH, CoverRow.REMOVE, CoverRow.RESET),
            CoverTexts.rows(plain.copy(coverPath = "/c.webp", coverState = CoverState.SET), CoverOptions(true, true))
        )
        val removed = plain.copy(coverState = CoverState.REMOVED)
        val nothing = CoverOptions(folder = false, screenScraper = false)
        assertEquals(listOf(CoverRow.RESET), CoverTexts.rows(removed, nothing))
    }

    @Test fun `state and outcome texts`() {
        val none = CoverOptions(folder = false, screenScraper = false)
        assertEquals(CoverTexts.NO_SOURCE, CoverTexts.state(plain, none))
        assertEquals(CoverTexts.NOT_YET, CoverTexts.state(plain, CoverOptions(folder = true, screenScraper = false)))
        assertEquals(CoverTexts.REMOVED, CoverTexts.state(plain.copy(coverState = CoverState.REMOVED), none))
        assertEquals(CoverTexts.UNKNOWN, CoverTexts.state(plain.copy(coverState = CoverState.NOT_FOUND), none))
        assertEquals("Cover saved", CoverTexts.outcome(CoverOutcome.Found))
        assertEquals(CoverTexts.NO_FOLDER_MATCH, CoverTexts.outcome(CoverOutcome.NotFound(byScreenScraper = false)))
        assertEquals(CoverTexts.NO_SS_MATCH, CoverTexts.outcome(CoverOutcome.NotFound(byScreenScraper = true)))
        assertEquals("Offline", CoverTexts.outcome(CoverOutcome.Failed("Offline")))
    }

    @Test fun `no cover yet points to Scrape library, which never runs unasked`() {
        assertEquals(
            "No cover yet. Find one here, or for every game with Settings › Cover art › Scrape library.",
            CoverTexts.NOT_YET
        )
        assertEquals("Find cover art for 1 game?", CoverTexts.offerTitle(1))
        assertEquals("Find cover art for 12 games?", CoverTexts.offerTitle(12))
    }

    @Test fun `search result labels`() {
        val chain = ScreenScraperRegions.chain("USA")
        val bare = SsGame("1", mapOf("us" to "Test Quest"), emptyList())
        assertEquals("Test Quest (no box art)", CoverTexts.resultLabel(bare, chain))
        val media = SsMedia("box-2D", "jp", "https://screenscraper.fr/m", "png")
        val boxed = SsGame("2", mapOf("jp" to "Tesuto"), listOf(media))
        assertEquals("Tesuto", CoverTexts.resultLabel(boxed, chain))
    }
}
