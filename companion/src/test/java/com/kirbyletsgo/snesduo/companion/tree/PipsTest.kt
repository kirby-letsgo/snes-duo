package com.kirbyletsgo.snesduo.companion.tree

import androidx.compose.ui.graphics.ImageBitmap
import com.kirbyletsgo.snesduo.companion.LayoutParser
import com.kirbyletsgo.snesduo.companion.style.CssParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipsTest {
    private val defaultCss = CssParser.parse(File("src/main/assets/companion/default.css").readText())
    private val full = ImageBitmap(1, 1)
    private val half = ImageBitmap(1, 1)
    private val empty = ImageBitmap(1, 1)
    private val icons = mapOf("atlas:i#full" to full, "atlas:i#half" to half, "atlas:i#empty" to empty)

    private fun tree(layout: String) =
        CompanionTree(LayoutParser.parse(layout), listOf(defaultCss), emptyList(), icons::get)

    private fun CompanionTree.pips() = root.children.filter { it.kind == CompanionNode.Kind.PIP }

    @Test
    fun heartsWithQuarters() {
        val t = tree(
            """{"type":"pips","value":"${'$'}hp","maxKey":"${'$'}max","per":8,
               "icon":"atlas:i#full","iconPart":"atlas:i#half","iconEmpty":"atlas:i#empty"}"""
        )
        t.update(mapOf("hp" to 20L, "max" to 32L)) // 2.5 of 4 hearts
        val pips = t.pips()
        assertEquals(4, pips.size)
        assertEquals(
            listOf(setOf("full"), setOf("full"), setOf("part", "q2"), setOf("empty")),
            pips.map { it.style.dynamicClasses }
        )
        assertSame(full, pips[0].image)
        assertSame(half, pips[2].image)
        assertSame(empty, pips[3].image)
        assertTrue(pips.all { it.isImage })
        assertEquals(setOf("pip"), pips[0].style.staticClasses)
    }

    @Test
    fun countFollowsMaxAndQuartersRound() {
        val t = tree("""{"type":"pips","value":"${'$'}v","maxKey":"${'$'}m","per":4}""")
        t.update(mapOf("v" to 1L, "m" to 8L))
        assertEquals(2, t.pips().size)
        assertEquals(setOf("part", "q1"), t.pips()[0].style.dynamicClasses)
        t.update(mapOf("v" to 7L, "m" to 12L))
        assertEquals(3, t.pips().size)
        assertEquals(setOf("part", "q3"), t.pips()[1].style.dynamicClasses)
        assertFalse(t.pips()[0].isImage) // no icon: CSS draws it
        t.update(mapOf("v" to 0L, "m" to 0L))
        assertEquals(0, t.pips().size)
    }

    @Test
    fun hugeBoundMaxDoesNotOverflow() {
        val t = tree("""{"type":"pips","value":"${'$'}v","maxKey":"${'$'}m","per":8}""")
        t.update(mapOf("v" to Long.MAX_VALUE, "m" to Long.MAX_VALUE))
        assertEquals(64, t.pips().size)
        assertTrue(t.pips().all { "full" in it.style.dynamicClasses })
        t.update(mapOf("v" to Long.MIN_VALUE, "m" to 16L))
        assertEquals(listOf(setOf("empty"), setOf("empty")), t.pips().map { it.style.dynamicClasses })
        t.update(mapOf("v" to Long.MIN_VALUE, "m" to Long.MIN_VALUE))
        assertEquals(0, t.pips().size)
    }

    @Test
    fun fixedMaxIsCappedAt64() {
        val t = tree("""{"type":"pips","value":"${'$'}v","max":1000}""")
        t.update(mapOf("v" to 3L))
        assertEquals(64, t.pips().size)
        assertEquals(3, t.pips().count { "full" in it.style.dynamicClasses })
    }
}
