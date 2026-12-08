package com.kirbyletsgo.snesduo.achievements

import com.kirbyletsgo.snesduo.engine.NativeRa
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** One server call from rcheevos. [postData] holds the login password or token: [toString] leaves it out. */
class RaRequest(val id: Int, val url: String, val postData: String?, val contentType: String?) {
    override fun toString() = "RaRequest(id=$id)"
}

/** The reply to request [id]: its HTTP status, or [RETRYABLE] / [CLIENT_ERROR] when no answer came; the raw body. */
class RaReply(val id: Int, val status: Int, val body: ByteArray) {
    override fun toString() = "RaReply(id=$id, status=$status, ${body.size} bytes)"

    companion object {
        /** Nothing usable came back and rcheevos shouldn't retry (refused URL, oversized body). */
        const val CLIENT_ERROR = NativeRa.STATUS_CLIENT_ERROR

        /** No answer (offline, timeout): rcheevos retries unlocks. */
        const val RETRYABLE = NativeRa.STATUS_RETRYABLE
    }
}

/** Sends [request] and calls [onReply] exactly once, on any thread, maybe at once. Never throws for the network. */
fun interface RaTransport {
    fun send(request: RaRequest, onReply: (RaReply) -> Unit)
}

/** RetroAchievements' hosts (rcheevos v12.5.0, rc_api_common.c). */
object RaUrls {
    private const val API_HOST = "retroachievements.org"
    private const val MEDIA_HOST = "media.retroachievements.org"
    private const val HTTPS_PORT = 443

    /** rcheevos' server calls: https on retroachievements.org, port 443, only. */
    fun isApi(url: String): Boolean = isHttpsOn(url, API_HOST)

    /** Badge images: https on media.retroachievements.org, port 443, only. */
    fun isMedia(url: String): Boolean = isHttpsOn(url, MEDIA_HOST)

    private fun isHttpsOn(url: String, host: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        return parsed.isHttps && parsed.host == host && parsed.port == HTTPS_PORT
    }
}

/** The HTTP client for RetroAchievements and its images, and a capped body reader. */
object RaHttp {
    /** Follows no redirect, so an https request can never end up somewhere else. */
    fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_S, TimeUnit.SECONDS)
        .readTimeout(READ_S, TimeUnit.SECONDS)
        .callTimeout(CALL_S, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** The whole stream when it holds at most [maxBytes] (empty for none); null when it holds more. */
    fun readCapped(stream: InputStream?, maxBytes: Int): ByteArray? {
        if (stream == null) return ByteArray(0)
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        var n = stream.read(buffer)
        while (n >= 0) {
            if (out.size() + n > maxBytes) return null
            out.write(buffer, 0, n)
            n = stream.read(buffer)
        }
        return out.toByteArray()
    }

    private const val CONNECT_S = 15L
    private const val READ_S = 30L
    private const val CALL_S = 60L
    private const val BUFFER_BYTES = 16 * 1024
}

/**
 * [RaTransport] over OkHttp's async calls. Only [allowed] URLs are requested (RetroAchievements' https server); a
 * refused URL or a body over [maxBytes] answers [RaReply.CLIENT_ERROR], and a network failure [RaReply.RETRYABLE].
 * Statuses and bodies are passed on unchanged. Nothing is logged: the post data holds credentials.
 */
class OkHttpRaTransport(
    private val http: OkHttpClient,
    /** Built before the first request (AppGraph), so no native call happens inside a native callback. */
    private val userAgent: String,
    private val allowed: (String) -> Boolean = RaUrls::isApi,
    private val maxBytes: Int = MAX_BODY_BYTES
) : RaTransport {
    override fun send(request: RaRequest, onReply: (RaReply) -> Unit) {
        if (!allowed(request.url)) {
            onReply(RaReply(request.id, RaReply.CLIENT_ERROR, ByteArray(0)))
            return
        }
        val builder = Request.Builder().url(request.url).header("User-Agent", userAgent)
        request.postData?.let { builder.post(it.toRequestBody((request.contentType ?: FORM).toMediaTypeOrNull())) }
        http.newCall(builder.build()).enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) =
                    onReply(RaReply(request.id, RaReply.RETRYABLE, ByteArray(0)))

                override fun onResponse(call: Call, response: Response) = onReply(read(request.id, response))
            }
        )
    }

    private fun read(id: Int, response: Response): RaReply = response.use {
        try {
            val bytes = RaHttp.readCapped(it.body?.byteStream(), maxBytes)
            if (bytes == null) RaReply(id, RaReply.CLIENT_ERROR, ByteArray(0)) else RaReply(id, it.code, bytes)
        } catch (ignored: IOException) {
            RaReply(id, RaReply.RETRYABLE, ByteArray(0))
        }
    }

    private companion object {
        const val FORM = "application/x-www-form-urlencoded"
        const val MAX_BODY_BYTES = 4 * 1024 * 1024
    }
}
