package com.kirbyletsgo.snesduo.achievements

import android.app.Application
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class RaImagesTest {
    private val server = MockWebServer()

    @Before fun start() = server.start()

    @After fun stop() = server.shutdown()

    private fun png(width: Int, height: Int): Buffer {
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, out)
        return Buffer().write(out.toByteArray())
    }

    private fun images(maxCacheBytes: Int = 4 * 1024 * 1024) =
        RaImages(RaHttp.client(), allowed = { true }, maxCacheBytes = maxCacheBytes)

    @Test fun `a badge is downloaded once, then served from memory`() {
        server.enqueue(MockResponse().setBody(png(64, 64)))
        val url = server.url("/Badge/00001.png").toString()
        val images = images()
        assertEquals(64, images.load(url)!!.width)
        assertEquals(64, images.load(url)!!.width)
        assertEquals(1, server.requestCount)
    }

    @Test fun `the memory cache is bounded in bytes`() {
        val images = images(maxCacheBytes = 64 * 64 * 4) // room for exactly one 64x64 ARGB badge
        repeat(3) { server.enqueue(MockResponse().setBody(png(64, 64))) }
        val first = server.url("/Badge/1.png").toString()
        images.load(first)
        images.load(server.url("/Badge/2.png").toString()) // evicts the first
        images.load(first)
        assertEquals(3, server.requestCount)
    }

    @Test fun `only RetroAchievements media is fetched`() {
        val strict = RaImages(RaHttp.client())
        assertNull(strict.load(server.url("/Badge/00001.png").toString()))
        assertEquals(0, server.requestCount)
    }

    @Test fun `oversized images and failures give nothing`() {
        server.enqueue(MockResponse().setBody(png(1024, 8)))
        assertNull(images().load(server.url("/wide.png").toString()))
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(images().load(server.url("/missing.png").toString()))
    }
}
