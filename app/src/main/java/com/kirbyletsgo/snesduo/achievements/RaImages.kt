package com.kirbyletsgo.snesduo.achievements

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Achievement badges: [allowed] URLs only (RetroAchievements' https media host), at most 256 KiB and 512 px a side.
 * Kept in memory only, in a cache of at most [maxCacheBytes] of bitmaps (a new process fetches them again; they're
 * 64x64 PNGs). Only a running session asks for badges, so only while logged in.
 */
class RaImages(
    private val http: OkHttpClient,
    private val allowed: (String) -> Boolean = RaUrls::isMedia,
    maxCacheBytes: Int = CACHE_BYTES
) {
    private val memory = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** The image at [url], or null (not allowed, too big, unreadable, or offline). Blocking: call on an IO thread. */
    fun load(url: String): Bitmap? = memory.get(url) ?: fetch(url)?.also { memory.put(url, it) }

    private fun fetch(url: String): Bitmap? {
        if (!allowed(url)) return null
        return download(url)?.let(::decode)
    }

    private fun download(url: String): ByteArray? = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) RaHttp.readCapped(response.body?.byteStream(), MAX_BYTES) else null
        }
    } catch (ignored: IOException) {
        null
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sane = bounds.outWidth in 1..MAX_SIDE && bounds.outHeight in 1..MAX_SIDE
        return if (sane) BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else null
    }

    private companion object {
        const val MAX_BYTES = 256 * 1024
        const val MAX_SIDE = 512
        const val CACHE_BYTES = 4 * 1024 * 1024
    }
}
