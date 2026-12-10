package com.kirbyletsgo.snesduo.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerSessionsTest {
    private var now = 0L
    private val sessions = PlayerSessions(clock = { now })
    private val zelda = RunningGame(0x777L, "Zelda")

    /** Reserve and begin, as the library and the player do. */
    private fun start(game: RunningGame, quit: () -> Unit = {}): Long {
        val token = sessions.reserve(game)!!
        assertTrue(sessions.begin(token, quit))
        return token
    }

    @Test fun `nothing running means start`() {
        assertEquals(LaunchDecision.Start, sessions.decide(1L))
    }

    @Test fun `same game is brought forward, another asks to switch`() {
        start(zelda)
        assertEquals(LaunchDecision.BringForward, sessions.decide(0x777L))
        assertEquals(LaunchDecision.Switch(zelda), sessions.decide(1L))
    }

    @Test fun `ending with the current token clears the session`() {
        val token = start(zelda)
        sessions.end(token)
        assertNull(sessions.running.value)
    }

    @Test fun `a stale token does not end a newer session`() {
        val old = start(zelda)
        sessions.end(old)
        val mario = RunningGame(1L, "Mario")
        start(mario)
        sessions.end(old)
        assertEquals(mario, sessions.running.value)
    }

    @Test fun `requestQuit asks the running player to close`() {
        var quit = 0
        start(zelda) { quit++ }
        sessions.requestQuit()
        assertEquals(1, quit)
    }

    @Test fun `awaitIdle returns once the game has ended`() = runTest {
        val token = start(zelda)
        val waiter = async { sessions.awaitIdle(timeoutMs = 5_000) }
        runCurrent()
        assertFalse(waiter.isCompleted)
        sessions.end(token)
        assertTrue(waiter.await())
    }

    @Test fun `awaitIdle gives up after the timeout`() = runTest {
        start(zelda)
        assertFalse(sessions.awaitIdle(timeoutMs = 1_000))
    }

    @Test fun `a detached session is closing - start goes through awaitIdle, quit is a no-op`() {
        var quit = 0
        val token = start(zelda) { quit++ }
        sessions.detach(token)
        assertEquals(LaunchDecision.Start, sessions.decide(0x777L))
        assertEquals(LaunchDecision.Start, sessions.decide(1L))
        sessions.requestQuit()
        assertEquals(0, quit)
        assertEquals(zelda, sessions.running.value)
    }

    @Test fun `detach with a stale token is ignored`() {
        val old = start(zelda)
        sessions.end(old)
        val mario = RunningGame(1L, "Mario")
        start(mario)
        sessions.detach(old)
        assertEquals(LaunchDecision.BringForward, sessions.decide(1L))
    }

    @Test fun `awaitIdle after detach still waits for end`() = runTest {
        val token = start(zelda)
        sessions.detach(token)
        val waiter = async { sessions.awaitIdle(timeoutMs = 5_000) }
        runCurrent()
        assertFalse(waiter.isCompleted)
        sessions.end(token)
        assertTrue(waiter.await())
        assertEquals(LaunchDecision.Start, sessions.decide(0x777L))
    }

    @Test fun `a new session after a closing one is not closing`() {
        val token = start(zelda)
        sessions.detach(token)
        sessions.end(token)
        start(zelda)
        assertEquals(LaunchDecision.BringForward, sessions.decide(0x777L))
    }

    @Test fun `a reservation counts as running before the player begins`() {
        val token = sessions.reserve(zelda)!!
        assertEquals(zelda, sessions.running.value)
        assertEquals(LaunchDecision.BringForward, sessions.decide(0x777L))
        assertNull(sessions.reserve(RunningGame(1L, "Mario")))
        assertTrue(sessions.begin(token) {})
    }

    @Test fun `begin refuses a token that isn't the reserved one`() {
        val token = sessions.reserve(zelda)!!
        assertFalse(sessions.begin(token + 1) {})
        assertTrue(sessions.begin(token) {})
        assertFalse(sessions.begin(token) {}) // adopted only once
    }

    @Test fun `begin refuses after the session ended or was detached`() {
        val token = sessions.reserve(zelda)!!
        sessions.end(token)
        assertFalse(sessions.begin(token) {})
        val again = sessions.reserve(zelda)!!
        sessions.detach(again)
        assertFalse(sessions.begin(again) {})
    }

    @Test fun `a reservation the player never adopted expires`() {
        sessions.reserve(zelda)!!
        now += 9_000
        assertEquals(LaunchDecision.BringForward, sessions.decide(0x777L))
        now += 2_000
        assertEquals(LaunchDecision.Start, sessions.decide(0x777L))
        assertNull(sessions.running.value)
        assertTrue(sessions.reserve(zelda) != null)
    }

    @Test fun `an adopted session never expires`() {
        start(zelda)
        now += 60_000
        assertEquals(LaunchDecision.BringForward, sessions.decide(0x777L))
    }

    @Test fun `a refused begin tells another game apart from this game's own closed session`() {
        val token = start(zelda)
        assertFalse(sessions.begin(token) {}) // recreated player: the token was already adopted
        assertFalse(sessions.heldByAnother(token))
        sessions.detach(token)
        assertFalse(sessions.heldByAnother(token))
        sessions.end(token)
        assertFalse(sessions.begin(token) {}) // restored after the game ended (or the process died)
        assertFalse(sessions.heldByAnother(token))
        start(RunningGame(0x888L, "Mario"))
        assertTrue(sessions.heldByAnother(token))
    }
}
