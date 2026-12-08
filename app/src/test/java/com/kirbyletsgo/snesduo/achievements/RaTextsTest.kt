package com.kirbyletsgo.snesduo.achievements

import org.junit.Assert.assertEquals
import org.junit.Test

class RaTextsTest {
    @Test fun `login failures`() {
        val wrong = RaTexts.loginFailed(RaResult.INVALID_CREDENTIALS, "x", byToken = false)
        assertEquals("Wrong user name or password", wrong)
        assertEquals(RaTexts.EXPIRED, RaTexts.loginFailed(RaResult.INVALID_CREDENTIALS, "x", byToken = true))
        assertEquals(RaTexts.EXPIRED, RaTexts.loginFailed(RaResult.EXPIRED_TOKEN, "x", byToken = true))
        assertEquals(RaTexts.NO_CONNECTION, RaTexts.loginFailed(RaResult.NO_RESPONSE, "", byToken = false))
        assertEquals("Account locked", RaTexts.loginFailed(RaResult.ACCESS_DENIED, "Account locked", byToken = false))
        assertEquals("Couldn't log in to RetroAchievements", RaTexts.loginFailed(-1, " ", byToken = false))
    }

    @Test fun `game texts`() {
        assertEquals("This game version isn't on RetroAchievements", RaTexts.gameFailed(RaResult.NO_GAME_LOADED, ""))
        assertEquals(RaTexts.OFFLINE_START, RaTexts.loginFailedAtStart(RaResult.NO_RESPONSE, ""))
        assertEquals(
            "Achievements are off for this game: ${RaTexts.EXPIRED}",
            RaTexts.loginFailedAtStart(RaResult.EXPIRED_TOKEN, "x")
        )
        assertEquals(RaTexts.OFFLINE_START, RaTexts.gameFailed(RaResult.NO_RESPONSE, ""))
        assertEquals("12 of 40 achievements unlocked", RaTexts.loaded(40, 12))
        assertEquals("No achievements for this game yet", RaTexts.loaded(0, 0))
        assertEquals("12 of 40 unlocked · 85 of 400 points", RaTexts.summary(intArrayOf(7001, 40, 12, 400, 85)))
    }
}
