// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.companion.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.util.Log
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.kirbyletsgo.snesduo.companion.AtlasRef
import com.kirbyletsgo.snesduo.companion.LayoutParser
import com.kirbyletsgo.snesduo.companion.PixelAtlas
import com.kirbyletsgo.snesduo.companion.PixelImage
import com.kirbyletsgo.snesduo.companion.style.CssParser
import com.kirbyletsgo.snesduo.companion.style.FontFace
import com.kirbyletsgo.snesduo.companion.ui.CompanionPlatform
import java.io.File

/**
 * Android side of the companion UI: pack fonts and images (every path checked to stay inside the pack) and blurred
 * box shadows. Everything is loaded once and cached. Main thread only.
 *
 * Pack files are untrusted: an image file over [MAX_IMAGE_BYTES] is skipped, one with more than [MAX_IMAGE_PIXELS]
 * pixels is decoded downsampled, and decoded images are kept up to [CACHE_BYTES] (least recently used go first). A
 * font file Android can't read is skipped (its family falls back to the next one, or the default).
 */
class AndroidCompanionPlatform(
    private val packDir: File,
    private val fontFaces: List<FontFace>,
    private val atlases: Map<String, PixelAtlas> = emptyMap()
) : CompanionPlatform {
    private val families = HashMap<List<String>, FontFamily>()
    private val bitmaps = object : LruCache<File, ImageBitmap>(CACHE_BYTES) {
        override fun sizeOf(key: File, value: ImageBitmap) = value.asAndroidBitmap().allocationByteCount
    }

    /** Image files that couldn't be decoded (or are too big): not tried again. Only existing pack files. */
    private val badImages = HashSet<File>()

    /** Rasterized atlas sprites; only ones that exist, so it holds at most every sprite of [atlases]. */
    private val sprites = HashMap<String, ImageBitmap>()

    override fun fontFamily(families: List<String>): FontFamily = this.families.getOrPut(families) {
        families.firstNotNullOfOrNull { family -> resolveFamily(family) } ?: FontFamily.Default
    }

    private fun resolveFamily(family: String): FontFamily? {
        if (family.startsWith(LayoutParser.ASSET_FONT_PREFIX)) {
            val file = packFile("assets/" + family.removePrefix(LayoutParser.ASSET_FONT_PREFIX)) ?: return null
            return if (readableFont(file)) FontFamily(Font(file)) else null
        }
        val faces = fontFaces.filter {
            it.family.equals(family, ignoreCase = true) && it.file.isFile && readableFont(it.file)
        }
        if (faces.isNotEmpty()) {
            return FontFamily(
                faces.map {
                    Font(
                        it.file,
                        FontWeight(it.weight.coerceIn(1, MAX_WEIGHT)),
                        if (it.italic) FontStyle.Italic else FontStyle.Normal
                    )
                }
            )
        }
        return when (family.lowercase()) {
            "serif" -> FontFamily.Serif
            "sans-serif", "system-ui", "ui-sans-serif" -> FontFamily.SansSerif
            "monospace", "ui-monospace" -> FontFamily.Monospace
            "cursive" -> FontFamily.Cursive
            else -> null
        }
    }

    override fun cssImage(url: String, baseDir: File?): ImageBitmap? = packFile(url, baseDir)?.let { bitmap(it) }

    /** An `asset:` path (relative to the pack's `assets/`) or an `atlas:<name>#<sprite>`; null when missing. */
    fun loadImage(key: String): ImageBitmap? = when {
        key.startsWith("asset:") -> packFile("assets/" + key.removePrefix("asset:"))?.let { bitmap(it) }
        key.startsWith(AtlasRef.PREFIX) -> sprites[key] ?: atlasSprite(key)?.let { sprite ->
            rasterize(sprite).also { sprites[key] = it }
        }
        else -> null
    }

    /** Sprites rasterized so far (for tests). */
    internal val cachedSprites: Int get() = sprites.size

    private fun atlasSprite(key: String): PixelImage? {
        val (atlas, sprite) = AtlasRef.parse(key) ?: return null
        return atlases[atlas]?.sprites?.get(sprite)
    }

    /** [image] as a new bitmap (callers cache). */
    fun rasterize(image: PixelImage): ImageBitmap =
        Bitmap.createBitmap(image.argb, image.width, image.height, Bitmap.Config.ARGB_8888).asImageBitmap()

    override fun setBlur(paint: Paint, radius: Float) {
        // A shadow layer is the blur Android's hardware renderer supports for shapes (API 28+).
        paint.asFrameworkPaint().setShadowLayer(radius, 0f, 0f, paint.color.toArgb())
    }

    private fun packFile(relativePath: String, baseDir: File? = null): File? =
        CssParser.resolveUrl(relativePath, baseDir ?: packDir, packDir)?.takeIf { it.isFile }

    private fun bitmap(file: File): ImageBitmap? {
        bitmaps.get(file)?.let { return it }
        if (file in badImages) return null
        val image = runCatching { decode(file) }
            .onFailure { Log.w(TAG, "Bad image $file", it) }
            .getOrNull()
        if (image == null) badImages += file else bitmaps.put(file, image)
        return image
    }

    /** [file] decoded within [MAX_IMAGE_PIXELS] (downsampled if need be); null when it isn't an image or too big. */
    private fun decode(file: File): ImageBitmap? {
        if (file.length() > MAX_IMAGE_BYTES) {
            Log.w(TAG, "Image $file is over ${MAX_IMAGE_BYTES / MB} MB: skipped")
            return null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
        }
        return BitmapFactory.decodeFile(file.path, options)?.asImageBitmap()
    }

    /** Whether Android can make a typeface of [file]; Compose would throw while drawing text otherwise. */
    private fun readableFont(file: File): Boolean {
        val ok = runCatching { Typeface.Builder(file).build() != null }.getOrDefault(false)
        if (!ok) Log.w(TAG, "Unreadable font $file: skipped")
        return ok
    }

    companion object {
        private const val TAG = "CompanionPlatform"
        private const val MAX_WEIGHT = 1000
        private const val MB = 1024 * 1024

        /** Bigger image files are skipped: decoding one would hold up the companion screen. */
        const val MAX_IMAGE_BYTES = 8 * MB

        /** Decoded pixels per image (16 MB as ARGB); bigger images are downsampled to fit. */
        const val MAX_IMAGE_PIXELS = 4 * MB

        /** Decoded images kept at once. */
        const val CACHE_BYTES = 48 * MB

        /** The smallest power-of-two `inSampleSize` that brings a [width] x [height] image within [maxPixels]. */
        fun sampleSize(width: Int, height: Int, maxPixels: Int = MAX_IMAGE_PIXELS): Int {
            var sample = 1
            while (ceilDiv(width, sample) * ceilDiv(height, sample) > maxPixels) sample *= 2
            return sample
        }

        private fun ceilDiv(a: Int, b: Int): Long = (a.toLong() + b - 1) / b
    }
}
