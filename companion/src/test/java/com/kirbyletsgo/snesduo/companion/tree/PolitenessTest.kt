package com.kirbyletsgo.snesduo.companion.tree

import com.kirbyletsgo.snesduo.companion.LayoutParser
import org.junit.Assert.assertEquals
import org.junit.Test

class PolitenessTest {
    private var now = 0L

    /** pages(main: button -> navigate other, other: text, battle: text) */
    private fun tree(): CompanionTree {
        val layout = LayoutParser.parse(
            """
            {"type":"pages","pages":[
              {"name":"main","child":{"type":"button","text":"Go","onClick":{"navigate":"other"}}},
              {"name":"other","child":{"type":"text","text":"other"}},
              {"name":"battle","child":{"type":"text","text":"battle"}}
            ]}
            """.trimIndent()
        )
        return CompanionTree(layout).also { it.clock = { now } }
    }

    private fun CompanionTree.page() = ui["page"]

    @Test
    fun scriptNavigationAppliesWhenNobodyTapped() {
        val tree = tree()
        now = 10_000
        tree.updateFromScript(mapOf("ui" to mapOf("navigate" to "battle")))
        assertEquals("battle", tree.page())
    }

    @Test
    fun scriptNavigationWaitsUntilTheTapIsOld() {
        val tree = tree()
        now = 1_000
        tree.tap(tree.root.children[0]) // the button on page "main"
        assertEquals("other", tree.page())

        now = 2_000
        tree.updateFromScript(mapOf("ui" to mapOf("navigate" to "battle")))
        assertEquals("other", tree.page())

        now = 1_000 + CompanionTree.POLITE_MS
        tree.updateFromScript(emptyMap())
        assertEquals("battle", tree.page())
    }

    @Test
    fun heldActionsRunInOrder() {
        val tree = tree()
        now = 1_000
        tree.tap(tree.root.children[0])
        now = 1_500
        tree.updateFromScript(mapOf("ui" to mapOf("navigate" to "battle")))
        now = 2_000
        tree.updateFromScript(mapOf("ui" to mapOf("back" to true)))
        now = 6_000
        tree.updateFromScript(emptyMap())
        // battle was entered and left while the player was busy: they end where they were.
        assertEquals("other", tree.page())
    }

    @Test
    fun tapOnANodeWithoutOnClickDoesNothing() {
        val tree = tree()
        tree.tap(tree.root) // pages node: no onClick
        assertEquals("main", tree.page())
    }

    /** pages(main: [input "name", drop box], battle: text) */
    private fun interactiveTree(): CompanionTree {
        val layout = LayoutParser.parse(
            """
            {"type":"pages","pages":[
              {"name":"main","child":{"type":"column","children":[
                {"type":"input","state":"name"},
                {"type":"box","onDrop":{"set":{"dropped":1}}}
              ]}},
              {"name":"battle","child":{"type":"text","text":"battle"}}
            ]}
            """.trimIndent()
        )
        return CompanionTree(layout).also { it.clock = { now } }
    }

    private fun CompanionTree.mainChild(i: Int) = root.children[0].children[i]

    @Test
    fun typingHoldsScriptNavigation() {
        val tree = interactiveTree()
        now = 1_000
        tree.mainChild(0).input!!.onChange("Bo")
        now = 2_000
        tree.updateFromScript(mapOf("ui" to mapOf("navigate" to "battle")))
        assertEquals("main", tree.page())
        now = 1_000 + CompanionTree.POLITE_MS
        tree.updateFromScript(emptyMap())
        assertEquals("battle", tree.page())
    }

    @Test
    fun dragAndDropHoldScriptNavigation() {
        val tree = interactiveTree()
        now = 1_000
        tree.setDragging(tree.mainChild(1), true)
        now = 3_000
        tree.mainChild(1).onDrop!!.invoke("payload")
        now = 1_000 + CompanionTree.POLITE_MS
        tree.updateFromScript(mapOf("ui" to mapOf("navigate" to "battle")))
        assertEquals("main", tree.page()) // the drop at 3 s restarted the wait
        now = 3_000 + CompanionTree.POLITE_MS
        tree.updateFromScript(emptyMap())
        assertEquals("battle", tree.page())
    }
}
