package com.kirbyletsgo.snesduo.ui.cover

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.library.artwork.CoverImages
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Size the library card's cover is decoded for. */
internal val CardCoverSize = 220.dp

/** Decoded covers in a small memory cache keyed by file and size, so scrolling the grid doesn't decode again. */
object CoverBitmaps {
    private const val CACHE_BYTES = 24 * 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun key(path: String, maxPx: Int) = "$maxPx:$path"

    fun cached(path: String, maxPx: Int): ImageBitmap? = cache.get(key(path, maxPx))?.asImageBitmap()

    /** Decodes [path] for about [maxPx] square (bounded and subsampled); null when missing or unreadable. Blocking. */
    fun load(path: String, maxPx: Int): ImageBitmap? {
        cached(path, maxPx)?.let { return it }
        val bitmap = CoverImages.decode(File(path), maxPx, maxPx) ?: return null
        cache.put(key(path, maxPx), bitmap)
        return bitmap.asImageBitmap()
    }
}

/** The cover at [path] decoded off the main thread for [size]; null while loading and when there is none. */
@Composable
fun rememberCover(path: String?, size: Dp): ImageBitmap? {
    val px = with(LocalDensity.current) { size.roundToPx() }
    // remember + LaunchedEffect rather than produceState: lint's ProduceStateDoesNotAssignValue misfires on it here.
    var image by remember(path, px) { mutableStateOf(path?.let { CoverBitmaps.cached(it, px) }) }
    LaunchedEffect(path, px) {
        image = if (path == null) null else withContext(Dispatchers.IO) { CoverBitmaps.load(path, px) }
    }
    return image
}

/** The cover, or [fallback] when there's none. */
@Composable
fun CoverImage(path: String?, description: String, size: Dp, modifier: Modifier, fallback: @Composable () -> Unit) {
    val image = rememberCover(path, size)
    if (image == null) {
        fallback()
    } else {
        Image(image, contentDescription = description, contentScale = ContentScale.Fit, modifier = modifier)
    }
}

/** A game without a cover: its title's first letter in a rounded box. */
@Composable
fun CoverLetter(title: String, modifier: Modifier = Modifier) {
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                title.trim().take(1).uppercase().ifEmpty { "?" },
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
