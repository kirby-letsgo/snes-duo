package com.kirbyletsgo.snesduo.achievements

import com.kirbyletsgo.snesduo.settings.RaLogin
import com.kirbyletsgo.snesduo.settings.RaLoginStore
import com.kirbyletsgo.snesduo.settings.TestCipher
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RaClientTest {
    @get:Rule val tmp = TemporaryFolder()

    private val native = FakeRaNative()
    private val sent = LinkedBlockingQueue<RaRequest>()
    private val answers = ConcurrentHashMap<Int, (RaReply) -> Unit>()
    private val transport = RaTransport { request, onReply ->
        answers[request.id] = onReply
        sent.put(request)
    }
    private val executor = Executors.newSingleThreadScheduledExecutor { Thread(it, "test-ra") }
    private val file get() = File(tmp.root, "secrets/retroachievements.bin")
    private val store by lazy { RaLoginStore(file, TestCipher()) }
    private val client by lazy { RaClient(native, transport, store, executor, tickMs = 10L, log = {}) }

    @After fun stop() {
        executor.shutdownNow()
    }

    /** Waits for the retroachievements thread to finish what was queued (twice: tasks queue more tasks). */
    private fun settle() {
        repeat(2) { executor.submit {}.get(5, TimeUnit.SECONDS) }
    }

    private fun nextRequest(): RaRequest = sent.poll(5, TimeUnit.SECONDS)!!

    private fun answer(request: RaRequest, status: Int, body: String = "") {
        answers.getValue(request.id)(RaReply(request.id, status, body.toByteArray()))
        settle()
    }

    /** The fake server: 200 logs in, a missing answer is "no response", anything else an expired token. */
    private fun serverAnswersLogins() {
        native.onDeliver = { _, status, body ->
            when (status) {
                200 -> native.event(RaEventType.LOGIN_OK, value = 120, a = "tester", b = "Tester", c = "tok-1")
                RaReply.RETRYABLE -> native.event(RaEventType.LOGIN_FAILED, value = RaResult.NO_RESPONSE)
                else -> native.event(RaEventType.LOGIN_FAILED, value = RaResult.EXPIRED_TOKEN, a = body)
            }
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < end) { "timed out" }
            Thread.sleep(5)
        }
    }

    @Test fun `logged out, nothing goes online and a game gets no session`() {
        assertNull(client.openSession())
        client.restore()
        settle()
        assertTrue(sent.isEmpty())
        assertEquals(RaAccount.LoggedOut, client.account.value)
    }

    @Test fun `logging in stores the token encrypted and never the password`() {
        serverAnswersLogins()
        client.logIn("tester", "hunter2-pw")
        val request = nextRequest()
        assertTrue(request.postData!!.contains("p=hunter2-pw"))
        assertFalse(request.toString().contains("hunter2"))
        answer(request, 200)
        assertEquals(RaAccount.LoggedIn("tester", "Tester", 120), client.account.value)
        assertEquals(RaLogin("tester", "tok-1"), store.load())
        val disk = String(file.readBytes(), Charsets.ISO_8859_1)
        assertFalse(disk.contains("tok-1"))
        assertFalse(disk.contains("hunter2"))
    }

    @Test fun `replies reach rcheevos on the retroachievements thread`() {
        serverAnswersLogins()
        client.logIn("tester", "pw")
        answer(nextRequest(), 200)
        assertEquals("test-ra", native.delivered.single().second)
    }

    @Test fun `a stored token logs in again`() {
        store.save(RaLogin("tester", "tok-1"))
        serverAnswersLogins()
        client.restore()
        val request = nextRequest()
        assertTrue(request.postData!!.contains("t=tok-1"))
        assertTrue(native.calls.contains("loginToken:tester"))
        answer(request, 200)
        assertEquals(RaAccount.LoggedIn("tester", "Tester", 120), client.account.value)
    }

    @Test fun `an expired token is forgotten and Settings says so`() {
        store.save(RaLogin("tester", "tok-1"))
        serverAnswersLogins()
        client.restore()
        answer(nextRequest(), 401, "expired")
        assertEquals(RaAccount.Failed(RaTexts.EXPIRED, canRetry = false), client.account.value)
        settle()
        assertNull(store.load())
        assertNull(client.openSession())
    }

    @Test fun `offline, the token is kept and a game still gets a session`() {
        store.save(RaLogin("tester", "tok-1"))
        serverAnswersLogins()
        client.restore()
        answer(nextRequest(), RaReply.RETRYABLE)
        assertEquals(RaAccount.Failed(RaTexts.NO_CONNECTION, canRetry = true), client.account.value)
        assertNotNull(store.load())
        assertNotNull(client.openSession())
    }

    @Test fun `logging out forgets the login and stops the game's achievements`() {
        serverAnswersLogins()
        client.logIn("tester", "pw")
        answer(nextRequest(), 200)
        val session = client.openSession()!!
        session.start("/staged/game.sfc")
        client.logOut()
        settle()
        assertTrue(native.calls.contains("logout"))
        assertNull(store.load())
        assertFalse(file.exists())
        assertEquals(RaAccount.LoggedOut, client.account.value)
        assertEquals(RaGameState.Unavailable(RaTexts.LOGGED_OUT), session.state.value)
    }

    @Test fun `waiting unlocks are retried by idle only while no game runs`() {
        client.ensureInit()
        native.event(RaEventType.DISCONNECTED)
        waitUntil { native.count("idle") >= 2 }
        val session = RaSession(client, native)
        session.start("/staged/game.sfc")
        settle()
        val during = native.count("idle")
        Thread.sleep(100)
        assertTrue(native.count("idle") <= during + 1) // at most one tick was already running
        session.close()
        waitUntil { native.count("idle") >= during + 3 }
        native.event(RaEventType.RECONNECTED)
        settle()
        val after = native.count("idle")
        Thread.sleep(100)
        assertTrue(native.count("idle") <= after + 1)
    }

    @Test fun `without the native library Settings says so instead of waiting on the login`() {
        native.failInit = true
        client.logIn("tester", "pw")
        settle()
        assertEquals(RaAccount.Failed(RaTexts.UNAVAILABLE, canRetry = false), client.account.value)
        assertTrue(sent.isEmpty())
    }

    @Test fun `without the native library a stored login isn't stuck logging in`() {
        store.save(RaLogin("tester", "tok-1"))
        native.failInit = true
        client.restore()
        settle()
        assertEquals(RaAccount.Failed(RaTexts.UNAVAILABLE, canRetry = false), client.account.value)
    }

    @Test fun `logging out forgets the login even without the native library`() {
        store.save(RaLogin("tester", "tok-1"))
        native.failInit = true
        client.logOut()
        settle()
        assertNull(store.load())
        assertEquals(RaAccount.LoggedOut, client.account.value)
        assertFalse(native.calls.contains("logout"))
    }

    @Test fun `a native failure in the idle ticker stops it and says so`() {
        client.ensureInit()
        native.failIdle = true
        native.event(RaEventType.DISCONNECTED)
        waitUntil { client.account.value is RaAccount.Failed }
        settle()
        assertEquals(RaAccount.Failed(RaTexts.UNAVAILABLE, canRetry = false), client.account.value)
        val idles = native.count("idle")
        Thread.sleep(100)
        assertEquals(idles, native.count("idle"))
    }
}
