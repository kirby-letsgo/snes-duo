// Adapted from gba-duo (khumam, GPL v3).
package com.kirbyletsgo.snesduo.library.artwork

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Untrusted image bytes (a download, a file in the artwork folder) in, the cover the cache keeps out. Only PNG, JPEG
 * and WebP by their magic bytes, at most [MAX_INPUT_BYTES]. Dimensions are read first (inJustDecodeBounds) and must
 * be sane (32–12 000 px, at most 4:1). The decode is subsampled (inSampleSize), scaled to at most [MAX_SIDE] on the
 * long side and re-encoded as lossy WebP. Anything else gives null.
 */
object CoverImages {
    const val MAX_INPUT_BYTES = 6 * 1024 * 1024
    const val MAX_SIDE = 480
    private const val MIN_SIDE = 32
    private const val MAX_DIMENSION = 12_000
    private const val MAX_ASPECT = 4
    private const val WEBP_QUALITY = 82
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val RIFF = "RIFF".toByteArray()
    private val WEBP = "WEBP".toByteArray()

    fun encode(bytes: ByteArray): ByteArray? {
        if (bytes.size > MAX_INPUT_BYTES || !isImage(bytes)) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (!acceptsSize(bounds.outWidth, bounds.outHeight)) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(max(bounds.outWidth, bounds.outHeight), MAX_SIDE)
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val scaled = scaleDown(decoded)
        val out = ByteArrayOutputStream()
        val ok = scaled.compress(Bitmap.CompressFormat.WEBP_LOSSY, WEBP_QUALITY, out)
        if (scaled !== decoded) scaled.recycle()
        decoded.recycle()
        return out.toByteArray().takeIf { ok }
    }

    /** Whether an image this size is worth decoding: not a sliver, not a decompression bomb, at most 4:1. */
    fun acceptsSize(width: Int, height: Int): Boolean {
        val short = min(width, height)
        val long = max(width, height)
        return short >= MIN_SIDE && long <= MAX_DIMENSION && long <= short * MAX_ASPECT
    }

    /** Reads at most [MAX_INPUT_BYTES] from [stream]; null when there is more. */
    fun readBounded(stream: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var n = stream.read(buffer)
        while (n >= 0) {
            if (out.size() + n > MAX_INPUT_BYTES) return null
            out.write(buffer, 0, n)
            n = stream.read(buffer)
        }
        return out.toByteArray()
    }

    /** A cached cover decoded for a view of about [maxWidth]×[maxHeight] px; null when missing or unreadable. */
    fun decode(file: File, maxWidth: Int, maxHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (!acceptsSize(bounds.outWidth, bounds.outHeight)) return null
        val sample = min(sampleSize(bounds.outWidth, maxWidth), sampleSize(bounds.outHeight, maxHeight))
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun isImage(b: ByteArray): Boolean =
        startsWith(b, PNG, 0) || startsWith(b, JPEG, 0) || (startsWith(b, RIFF, 0) && startsWith(b, WEBP, 8))

    private fun startsWith(bytes: ByteArray, prefix: ByteArray, at: Int): Boolean =
        bytes.size >= at + prefix.size && prefix.indices.all { bytes[at + it] == prefix[it] }

    /** The largest power of two that keeps [size] at or above [target] after dividing. */
    private fun sampleSize(size: Int, target: Int): Int {
        var sample = 1
        while (size / (sample * 2) >= target) sample *= 2
        return sample
    }

    private fun scaleDown(bitmap: Bitmap): Bitmap {
        val long = max(bitmap.width, bitmap.height)
        if (long <= MAX_SIDE) return bitmap
        val scale = MAX_SIDE.toFloat() / long
        val w = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }
}
