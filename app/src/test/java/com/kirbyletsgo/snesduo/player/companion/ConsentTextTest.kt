package com.kirbyletsgo.snesduo.player.companion

import com.kirbyletsgo.snesduo.companion.PackMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsentTextTest {
    @Test fun `the title names the pack and the game`() {
        assertEquals("Let Demo change Zelda?", ConsentText.title("Demo", "Zelda"))
        assertEquals("Let Demo change this game?", ConsentText.title("Demo", ""))
    }

    @Test fun `a pack made for this exact game has no warning`() {
        assertNull(ConsentText.warning(PackMatch.CRC, byTitle = false))
    }

    @Test fun `a title-only match says it was made for another version, picked or automatic`() {
        assertEquals(ConsentText.ANOTHER_VERSION, ConsentText.warning(PackMatch.TITLE, byTitle = false))
        assertEquals(ConsentText.ANOTHER_VERSION, ConsentText.warning(PackMatch.TITLE, byTitle = true))
        assertEquals(ConsentText.ANOTHER_VERSION, ConsentText.warning(PackMatch.CRC, byTitle = true))
    }

    @Test fun `a pack not made for this game says so`() {
        assertEquals(ConsentText.NOT_FOR_THIS_GAME, ConsentText.warning(PackMatch.NONE, byTitle = false))
    }

    @Test fun `the body mentions the safety state, and whether the answer is remembered`() {
        val kept = ConsentText.body("Demo", remembered = true)
        assertTrue(kept.contains("safety save state"))
        assertTrue(kept.contains("game's settings"))
        val once = ConsentText.body("Demo", remembered = false)
        assertTrue(once.contains("until you quit"))
        assertFalse(once.contains("game's settings"))
    }
}
