package com.kirbyletsgo.snesduo.achievements

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RaEventTest {
    private fun decode(
        type: Int,
        id: Int = 0,
        value: Int = 0,
        value2: Int = 0,
        a: String? = null,
        b: String? = null,
        c: String? = null
    ) = RaEvent.decode(type, id, value, value2, a, b, c)

    @Test fun `account and game events`() {
        val ok = decode(RaEventType.LOGIN_OK, value = 120, a = "tester", b = "Tester", c = "tok") as RaEvent.LoginOk
        assertEquals("tester" to "tok", ok.user to ok.token)
        assertFalse(ok.toString().contains("tok"))
        assertNull(decode(RaEventType.LOGIN_OK, a = "tester")) // no token: not a usable login
        assertEquals(
            RaEvent.LoginFailed(RaResult.NO_RESPONSE, "x"),
            decode(RaEventType.LOGIN_FAILED, value = -32, a = "x")
        )
        assertEquals(RaEvent.GameLoaded(7001, "Cart", 40, 12), decode(RaEventType.GAME_LOADED, 7001, 40, 12, "Cart"))
        assertEquals(
            RaEvent.GameFailed(-29, "Unknown game"),
            decode(RaEventType.GAME_FAILED, value = -29, a = "Unknown game")
        )
    }

    @Test fun `indicator events`() {
        assertEquals(
            RaEvent.Unlocked(5501, "Press A", "Hold A", 5, "https://b/1.png"),
            decode(RaEventType.UNLOCKED, 5501, 5, 0, "Press A", "Hold A", "https://b/1.png")
        )
        assertEquals(RaEvent.Challenge(9, true, "u"), decode(RaEventType.CHALLENGE_SHOW, 9, c = "u"))
        assertEquals(RaEvent.Challenge(9, false, null), decode(RaEventType.CHALLENGE_HIDE, 9))
        assertEquals(
            RaEvent.Progress(9, "T", "3/10", "u"),
            decode(RaEventType.PROGRESS, 9, a = "T", b = "3/10", c = "u")
        )
        assertEquals(RaEvent.ProgressHidden, decode(RaEventType.PROGRESS_HIDE))
    }

    @Test fun `other events`() {
        assertEquals(RaEvent.GameCompleted("Cart"), decode(RaEventType.GAME_COMPLETED, a = "Cart"))
        assertEquals(
            RaEvent.ServerError("award_achievement", "No"),
            decode(RaEventType.SERVER_ERROR, a = "award_achievement", b = "No")
        )
        assertEquals(RaEvent.Disconnected, decode(RaEventType.DISCONNECTED))
        assertEquals(RaEvent.Reconnected, decode(RaEventType.RECONNECTED))
        // sd_ra sends no type 10-14 (leaderboards need hardcore in rcheevos 12.5); unknown types decode to null.
        assertNull(decode(12))
        assertNull(decode(99))
    }
}
