package com.kirbyletsgo.snesduo.library.artwork

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Local MockWebServer only (plain http on localhost); the client's own https check is in ScreenScraperClientTest. */
class OkHttpScraperHttpTest {
    private val server = MockWebServer()
    private val http = OkHttpScraperHttp("SNESDuo/test")

    @Before fun start() = server.start()

    @After fun stop() = server.shutdown()

    private fun url() = server.url("/api2/jeuInfos.php?x=1").toString()

    @Test fun `a body within the cap comes back with the user agent sent`() {
        server.enqueue(MockResponse().setBody("hello"))
        val reply = http.get(url(), 100)
        assertEquals(200, reply.code)
        assertArrayEquals("hello".toByteArray(), reply.body)
        assertFalse(reply.tooBig)
        assertEquals("SNESDuo/test", server.takeRequest().getHeader("User-Agent"))
    }

    @Test fun `a body over the cap is cut off, declared or chunked`() {
        server.enqueue(MockResponse().setBody("x".repeat(5000)))
        assertTrue(http.get(url(), 1000).tooBig)
        server.enqueue(MockResponse().setChunkedBody("x".repeat(5000), 512))
        val chunked = http.get(url(), 1000)
        assertTrue(chunked.tooBig)
        assertEquals(0, chunked.body.size)
    }

    @Test fun `a redirect is not followed`() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/elsewhere").toString()))
        server.enqueue(MockResponse().setBody("should not be fetched"))
        val reply = http.get(url(), 1000)
        assertEquals(302, reply.code)
        assertEquals(0, reply.body.size)
        assertEquals(1, server.requestCount)
    }

    @Test fun `an error status passes through with an empty body`() {
        server.enqueue(MockResponse().setResponseCode(429).setBody("Le nombre de threads..."))
        val reply = http.get(url(), 1000)
        assertEquals(429, reply.code)
        assertEquals(0, reply.body.size)
    }
}
