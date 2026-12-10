package com.kirbyletsgo.snesduo.ui.cover

import com.kirbyletsgo.snesduo.library.artwork.SsFailure
import com.kirbyletsgo.snesduo.library.artwork.SsGame
import com.kirbyletsgo.snesduo.library.artwork.SsResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class CoverSearchTest {
    private val games = listOf(SsGame("1", mapOf("us" to "Mario"), emptyList()))

    @Test fun `the reply to the search in flight lands`() {
        val waiting = CoverSearch("mario", busy = true, request = 3)
        val done = waiting.settle(3, SsResult.Ok(games))
        assertEquals(games, done.results)
        assertFalse(done.busy)
        assertEquals(emptyList<SsGame>(), waiting.settle(3, SsResult.NotFound).results)
        assertEquals(SsFailure.OFFLINE.message, waiting.settle(3, SsResult.Failed(SsFailure.OFFLINE)).error)
    }

    @Test fun `a stale reply is dropped`() {
        val newer = CoverSearch("zelda", busy = true, request = 5)
        assertSame(newer, newer.settle(4, SsResult.Ok(games)))
        val reopened = CoverSearch("zelda", request = 6) // a new dialog, nothing searched yet
        assertSame(reopened, reopened.settle(4, SsResult.Ok(games)))
    }
}
