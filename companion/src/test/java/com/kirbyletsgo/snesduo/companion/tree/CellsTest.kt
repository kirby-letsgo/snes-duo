package com.kirbyletsgo.snesduo.companion.tree

import androidx.compose.ui.graphics.ImageBitmap
import com.kirbyletsgo.snesduo.companion.LayoutParser
import com.kirbyletsgo.snesduo.companion.PixelImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CellsTest {
    private val painted = mutableListOf<PixelImage>()

    private val tree = CompanionTree(
        LayoutParser.parse(
            """{"type":"cells","value":"${'$'}map","columns":3,"palette":{"1":"#ff0000","2":"#00ff00"}}"""
        ),
        rasterize = { image ->
            painted += image
            ImageBitmap(image.width, image.height)
        }
    )

    @Test
    fun paintsOneBitmapPerChange() {
        assertTrue(tree.root.isImage)
        tree.update(mapOf("map" to "1020"))
        assertEquals(1, painted.size)
        val image = painted.single()
        assertEquals(3, image.width)
        assertEquals(2, image.height)
        assertEquals(0xFFFF0000.toInt(), image[0, 0])
        assertEquals(0, image[1, 0])
        assertEquals(0xFF00FF00.toInt(), image[2, 0])
        assertEquals(0, image[0, 1])
        tree.update(mapOf("map" to "1020"))
        assertEquals(1, painted.size) // unchanged string: no repaint
        tree.update(mapOf("map" to ""))
        assertNull(tree.root.image)
    }
}
