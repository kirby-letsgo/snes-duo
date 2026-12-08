package com.kirbyletsgo.snesduo.library.artwork

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * [ScraperHttp] over OkHttp. No redirect is ever followed (so an https request can't end up on http), bodies are
 * read up to the cap whatever Content-Length claims, and nothing is logged.
 */
class OkHttpScraperHttp(private val userAgent: String, timeoutMs: Long = 20_000L) : ScraperHttp {
    private val client = OkHttpClient.Builder()
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMs * 3, TimeUnit.MILLISECONDS)
        .followRedirects(false) // a 3xx comes back as itself; the client treats it as a bad reply
        .followSslRedirects(false)
        .build()

    override fun get(url: String, maxBytes: Int): HttpReply {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        client.newCall(request).execute().use { response ->
            val body = response.body
            if (!response.isSuccessful || body == null) return HttpReply(response.code, ByteArray(0))
            val bytes = if (body.contentLength() > maxBytes) null else readCapped(body.byteStream(), maxBytes)
            return bytes?.let { HttpReply(response.code, it) } ?: HttpReply(response.code, ByteArray(0), tooBig = true)
        }
    }

    private fun readCapped(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var n = stream.read(buffer)
        while (n >= 0) {
            if (out.size() + n > maxBytes) return null
            out.write(buffer, 0, n)
            n = stream.read(buffer)
        }
        return out.toByteArray()
    }
}
