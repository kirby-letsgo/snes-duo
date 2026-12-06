package com.kirbyletsgo.snesduo.player

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerSessionsTest {
    private val sessions = PlayerSessions()
    private val zelda = RunningGame(0x777L, "Zelda")

    @Test fun `nothing running means start`() {
        assertEquals(LaunchDecision.Start, sessions.decide(1L))
    }

    @Test fun `same game is brought forward, another asks to switch`() {
        sessions.begin(zelda) {}
        assertEquals(LaunchDecision.BringForward, sessions.decide(0x777L))
        assertEquals(LaunchDecision.Switch(zelda), sessions.decide(1L))
    }

    @Test fun `ending with the current token clears the session`() {
        val token = sessions.begin(zelda) {}
        sessions.end(token)
        assertNull(sessions.running.value)
    }

    @Test fun `a stale token does not end a newer session`() {
        val old = sessions.begin(zelda) {}
        val mario = RunningGame(1L, "Mario")
        sessions.begin(mario) {}
        sessions.end(old)
        assertEquals(mario, sessions.running.value)
    }

    @Test fun `requestQuit asks the running player to close`() {
        var quit = 0
        sessions.begin(zelda) { quit++ }
        sessions.requestQuit()
        assertEquals(1, quit)
    }

    @Test fun `awaitIdle returns once the game has ended`() = runTest {
        val token = sessions.begin(zelda) {}
        val waiter = async { sessions.awaitIdle(timeoutMs = 5_000) }
        runCurrent()
        assertFalse(waiter.isCompleted)
        sessions.end(token)
        assertTrue(waiter.await())
    }

    @Test fun `awaitIdle gives up after the timeout`() = runTest {
        sessions.begin(zelda) {}
        assertFalse(sessions.awaitIdle(timeoutMs = 1_000))
    }

    @Test fun `a detached session is closing - start goes through awaitIdle, quit is a no-op`() {
        var quit = 0
        val token = sessions.begin(zelda) { quit++ }
        sessions.detach(token)
        assertEquals(LaunchDecision.Start, sessions.decide(0x777L))
        assertEquals(LaunchDecision.Start, sessions.decide(1L))
        sessions.requestQuit()
        assertEquals(0, quit)
        assertEquals(zelda, sessions.running.value)
    }

    @Test fun `detach with a stale token is ignored`() {
        val old = sessions.begin(zelda) {}
        val mario = RunningGame(1L, "Mario")
        sessions.begin(mario) {}
        sessions.detach(old)
        assertEquals(LaunchDecision.BringForward, sessions.decide(1L))
    }

    @Test fun `awaitIdle after detach still waits for end`() = runTest {
        val token = sessions.begin(zelda) {}
        sessions.detach(token)
        val waiter = async { sessions.awaitIdle(timeoutMs = 5_000) }
        runCurrent()
        assertFalse(waiter.isCompleted)
        sessions.end(token)
        assertTrue(waiter.await())
        assertEquals(LaunchDecision.Start, sessions.decide(0x777L))
    }

    @Test fun `a new session after a closing one is not closing`() {
        val token = sessions.begin(zelda) {}
        sessions.detach(token)
        sessions.end(token)
        sessions.begin(zelda) {}
        assertEquals(LaunchDecision.BringForward, sessions.decide(0x777L))
    }
}
