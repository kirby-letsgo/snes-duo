// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.companion.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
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
 */
class AndroidCompanionPlatform(
    private val packDir: File,
    private val fontFaces: List<FontFace>,
    private val atlases: Map<String, PixelAtlas> = emptyMap()
) : CompanionPlatform {
    private val families = HashMap<List<String>, FontFamily>()
    private val bitmaps = HashMap<File, ImageBitmap?>()

    /** Rasterized atlas sprites; only ones that exist, so it holds at most every sprite of [atlases]. */
    private val sprites = HashMap<String, ImageBitmap>()

    override fun fontFamily(families: List<String>): FontFamily = this.families.getOrPut(families) {
        families.firstNotNullOfOrNull { family -> resolveFamily(family) } ?: FontFamily.Default
    }

    private fun resolveFamily(family: String): FontFamily? {
        if (family.startsWith(LayoutParser.ASSET_FONT_PREFIX)) {
            val file = packFile("assets/" + family.removePrefix(LayoutParser.ASSET_FONT_PREFIX)) ?: return null
            return FontFamily(Font(file))
        }
        val faces = fontFaces.filter { it.family.equals(family, ignoreCase = true) && it.file.isFile }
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

    private fun bitmap(file: File): ImageBitmap? = bitmaps.getOrPut(file) {
        runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
            .onFailure { Log.w(TAG, "Bad image $file", it) }
            .getOrNull()
    }

    private companion object {
        const val TAG = "CompanionPlatform"
        const val MAX_WEIGHT = 1000
    }
}
