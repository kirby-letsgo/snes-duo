package com.kirbyletsgo.snesduo.companion.tree

import androidx.compose.ui.graphics.ImageBitmap
import com.kirbyletsgo.snesduo.companion.LayoutParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AtlasImageTest {
    @Test
    fun literalAndBoundAtlasSourcesLoad() {
        val asked = mutableListOf<String>()
        val tree = CompanionTree(
            LayoutParser.parse(
                """{"type":"column","children":[{"type":"image","src":"atlas:icons#heart"},
                   {"type":"image","src":"${'$'}icon"}]}"""
            ),
            loadImage = { key ->
                asked += key
                ImageBitmap(1, 1)
            }
        )
        assertNotNull(tree.root.children[0].image) // a literal atlas sprite loads at once
        tree.update(mapOf("icon" to "atlas:icons#star"))
        assertNotNull(tree.root.children[1].image)
        assertEquals(listOf("atlas:icons#heart", "atlas:icons#star"), asked)
    }
}
