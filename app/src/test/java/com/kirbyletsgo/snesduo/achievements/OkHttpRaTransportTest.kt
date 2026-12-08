package com.kirbyletsgo.snesduo.achievements

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OkHttpRaTransportTest {
    private val server = MockWebServer()
    private val http = RaHttp.client()

    @Before fun start() = server.start()

    @After fun stop() = server.shutdown()

    private fun transport(maxBytes: Int = 4096) =
        OkHttpRaTransport(http, "SNESDuo/test", allowed = { true }, maxBytes = maxBytes)

    private fun send(t: RaTransport, request: RaRequest): RaReply {
        val replies = LinkedBlockingQueue<RaReply>()
        t.send(request) { replies.put(it) }
        return replies.poll(5, TimeUnit.SECONDS)!!
    }

    private fun post(id: Int = 1) =
        RaRequest(id, server.url("/dorequest.php").toString(), "r=login2&u=a&p=b", "application/x-www-form-urlencoded")

    @Test fun `posts the form with the user agent and returns the status and body`() {
        server.enqueue(MockResponse().setBody("{\"Success\":true}"))
        val reply = send(transport(), post(id = 7))
        val recorded = server.takeRequest()
        assertEquals("POST", recorded.method)
        assertEquals("r=login2&u=a&p=b", recorded.body.readUtf8())
        assertTrue(recorded.getHeader("Content-Type")!!.startsWith("application/x-www-form-urlencoded"))
        assertEquals("SNESDuo/test", recorded.getHeader("User-Agent"))
        assertEquals(7, reply.id)
        assertEquals(200, reply.status)
        assertEquals("{\"Success\":true}", String(reply.body))
    }

    @Test fun `gets when there is no post data`() {
        server.enqueue(MockResponse().setBody("ok"))
        send(transport(), RaRequest(1, server.url("/x").toString(), null, null))
        assertEquals("GET", server.takeRequest().method)
    }

    @Test fun `an error status comes back as it is`() {
        server.enqueue(MockResponse().setResponseCode(503).setBody("busy"))
        val reply = send(transport(), post())
        assertEquals(503, reply.status)
        assertEquals("busy", String(reply.body))
    }

    @Test fun `a redirect is not followed`() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/other")))
        val reply = send(transport(), post())
        assertEquals(302, reply.status)
        assertEquals(1, server.requestCount)
    }

    @Test fun `a body over the cap is refused`() {
        server.enqueue(MockResponse().setBody("x".repeat(5000)))
        val reply = send(transport(maxBytes = 4096), post())
        assertEquals(RaReply.CLIENT_ERROR, reply.status)
        assertEquals(0, reply.body.size)
    }

    @Test fun `no connection is retryable`() {
        val reply = send(transport(), RaRequest(3, "http://127.0.0.1:1/dorequest.php", "r=ping", null))
        assertEquals(RaReply.RETRYABLE, reply.status)
        assertEquals(3, reply.id)
    }

    @Test fun `a URL outside RetroAchievements is never requested`() {
        val strict = OkHttpRaTransport(http, "SNESDuo/test")
        val reply = send(strict, post())
        assertEquals(RaReply.CLIENT_ERROR, reply.status)
        assertEquals(0, server.requestCount)
    }

    @Test fun `the post data never reaches toString`() {
        assertTrue("p=b" !in post().toString())
    }
}
