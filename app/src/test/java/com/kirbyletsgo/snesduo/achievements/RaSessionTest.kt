package com.kirbyletsgo.snesduo.achievements

import com.kirbyletsgo.snesduo.player.menu.RaMenu
import com.kirbyletsgo.snesduo.settings.RaLoginStore
import com.kirbyletsgo.snesduo.settings.TestCipher
import java.io.File
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RaSessionTest {
    private val native = FakeRaNative()
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private val client = RaClient(native, { _, _ -> }, RaLoginStore(File("unused"), TestCipher()), executor, log = {})

    @After fun stop() {
        executor.shutdownNow()
    }

    private fun session() = RaSession(client, native)

    @Test fun `start attaches memory and loads the game`() {
        session().start("/staged/game.sfc")
        val order = listOf("attach:true", "loadGame:/staged/game.sfc")
        assertEquals(order, native.calls.filter { it in order })
    }

    @Test fun `an unknown game turns achievements off for the session`() {
        val s = session()
        s.start("/staged/game.sfc")
        native.event(RaEventType.GAME_FAILED, value = RaResult.NO_GAME_LOADED, a = "Unknown game")
        assertEquals(RaGameState.Unavailable("This game version isn't on RetroAchievements"), s.state.value)
        assertEquals("This game version isn't on RetroAchievements", s.overlay.state.value.popup!!.title)
        assertNull(s.menu())
    }

    @Test fun `a restored state resets rcheevos before the next frame, never inside the call`() {
        val s = session()
        s.start("/staged/game.sfc")
        s.onProgressRestored()
        assertFalse(native.calls.contains("reset"))
        s.afterFrame()
        assertEquals(listOf("reset", "frame"), native.calls.takeLast(2))
        s.afterFrame()
        assertEquals(1, native.count("reset"))
    }

    @Test fun `a console reset resets rcheevos at once`() {
        val s = session()
        s.start("/staged/game.sfc")
        s.onConsoleReset()
        assertEquals("reset", native.calls.last())
    }

    @Test fun `a stale aborted load doesn't turn this game off`() {
        val s = session()
        s.start("/staged/game.sfc")
        native.event(RaEventType.GAME_FAILED, value = RaResult.ABORTED, a = "The requested game is no longer active")
        assertEquals(RaGameState.Loading, s.state.value)
    }

    @Test fun `a rejected token at start says so`() {
        val s = session()
        s.start("/staged/game.sfc")
        native.event(RaEventType.LOGIN_FAILED, value = RaResult.EXPIRED_TOKEN, a = "expired")
        assertEquals(RaGameState.Unavailable("Achievements are off for this game: ${RaTexts.EXPIRED}"), s.state.value)
    }

    @Test fun `offline at start, no achievements this session`() {
        val s = session()
        s.start("/staged/game.sfc")
        native.event(RaEventType.LOGIN_FAILED, value = RaResult.NO_RESPONSE)
        assertEquals(RaGameState.Unavailable(RaTexts.OFFLINE_START), s.state.value)
        assertNull(s.menu())
    }

    @Test fun `a session that never started leaves native alone`() {
        val s = session()
        s.close()
        assertTrue(native.calls.isEmpty())
    }

    @Test fun `close happens once`() {
        val s = session()
        s.start("/staged/game.sfc")
        s.close()
        s.close()
        assertEquals(1, native.count("unloadGame"))
        assertTrue(native.calls.contains("attach:false"))
    }

    @Test fun `a loaded game is ready, pops up its counts and fills the menu`() {
        val s = session()
        s.start("/staged/game.sfc")
        native.event(RaEventType.GAME_LOADED, id = 7001, value = 40, value2 = 12, a = "Test Cart")
        assertEquals(RaGameState.Ready(7001, "Test Cart"), s.state.value)
        val popup = s.overlay.state.value.popup!!
        assertEquals("Test Cart" to "12 of 40 achievements unlocked", popup.title to popup.text)
        native.achievementsFlat = arrayOf("5501", "5", "1", "Unlocked", "Press A", "Hold A", "", "100.0", null)
        native.summaryValues = intArrayOf(7001, 40, 12, 400, 85)
        native.presence = "Testing"
        s.afterFrame() // the emulation thread refreshes the rich presence line
        val row = AchievementRow(5501, 5, true, "Unlocked", "Press A", "Hold A", "", 100f, null)
        assertEquals(RaMenu("12 of 40 unlocked · 85 of 400 points", "Testing", listOf(row)), s.menu())
    }

    @Test fun `while loading, the menu says so`() {
        val s = session()
        s.start("/staged/game.sfc")
        assertEquals(RaSession.LOADING_MENU, s.menu())
        assertEquals(RaMenu(RaTexts.LOADING, "", emptyList()), RaSession.LOADING_MENU)
    }
}
