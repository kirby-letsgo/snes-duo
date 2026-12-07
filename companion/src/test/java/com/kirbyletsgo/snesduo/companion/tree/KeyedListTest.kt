package com.kirbyletsgo.snesduo.companion.tree

import com.kirbyletsgo.snesduo.companion.LayoutParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyedListTest {
    private val tree = CompanionTree(
        LayoutParser.parse(
            """{"type":"list","items":"${'$'}racers","key":"id","template":{"type":"text","text":"{name}"}}"""
        )
    )

    private fun rows() = tree.root.children.filter { it.kind == CompanionNode.Kind.WIDGET }

    private fun racers(vararg names: String) =
        mapOf("racers" to names.map { mapOf("id" to it.lowercase(), "name" to it) })

    @Test
    fun reorderMovesNodesInsteadOfRebinding() {
        tree.update(racers("Mario", "Luigi", "Peach"))
        val (mario, luigi, peach) = rows()
        tree.update(racers("Peach", "Mario", "Luigi"))
        assertEquals(listOf(peach, mario, luigi), rows())
        assertEquals(listOf("Peach", "Mario", "Luigi"), rows().map { it.text })
        assertEquals(
            listOf(peach.style, mario.style, luigi.style),
            tree.root.style.children.filter { it.type == "text" }
        )
    }

    @Test
    fun addsAndRemovesByKey() {
        tree.update(racers("Mario", "Luigi"))
        val mario = rows()[0]
        tree.update(racers("Toad", "Mario"))
        assertEquals(2, rows().size)
        assertSame(mario, rows()[1])
        assertEquals("Toad", rows()[0].text)
    }

    @Test
    fun repeatedOrMissingKeysFallBackToTheIndex() {
        val racers = listOf(mapOf("id" to "a", "name" to "1"), mapOf("id" to "a", "name" to "2"), mapOf("name" to "3"))
        tree.update(mapOf("racers" to racers))
        assertEquals(listOf("1", "2", "3"), rows().map { it.text })
        val first = rows()[0]
        tree.update(mapOf("racers" to listOf(mapOf("id" to "b", "name" to "x"))))
        assertNotSame(first, rows()[0])
        assertEquals(listOf("x"), rows().map { it.text })
    }

    @Test
    fun noDataKeyCollidesWithAFallbackKey() {
        // An empty key falls back to item 0's index key; data can't fake one, even with NUL characters.
        val racers = listOf(
            mapOf("id" to "", "name" to "1"),
            mapOf("id" to "\u0000#0", "name" to "2"),
            mapOf("id" to "0", "name" to "3"),
            mapOf("id" to "", "name" to "4")
        )
        tree.update(mapOf("racers" to racers))
        assertEquals(listOf("1", "2", "3", "4"), rows().map { it.text })
        assertEquals(4, rows().toSet().size)
        val second = rows()[1]
        tree.update(mapOf("racers" to racers.reversed()))
        assertEquals(listOf("4", "3", "2", "1"), rows().map { it.text })
        assertSame(second, rows()[2]) // "\u0000#0" is an ordinary key: its node moves with it
    }
}
