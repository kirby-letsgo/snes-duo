package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.companion.PackManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackChoiceRowsTest {
    private fun m(id: String, write: Boolean = false) = PackManifest.parse(
        """{"id":"$id","name":"${id.uppercase()}","version":"1.0","formatVersion":3,"match":{"title":["X"]}
           ${if (write) ",\"permissions\":[\"memory-write\"]" else ""}}"""
    )

    private val choices =
        PackChoices(exact = listOf(m("a", write = true)), mayWork = listOf(m("b")), others = listOf(m("c")))

    @Test fun `rows list automatic, none, then each group`() {
        val rows = PackChoiceRows.build(choices)
        assertEquals(
            listOf("Automatic (A)", "No companion", "A 1.0 · can change the game", "B 1.0", "C 1.0"),
            rows.map { it.label }
        )
        assertEquals(listOf(null, PACK_NONE, "a", "b", "c"), rows.map { it.value })
        assertEquals(
            listOf(null, null, PackChoiceRows.MADE_FOR, PackChoiceRows.MAY_WORK, PackChoiceRows.OTHERS),
            rows.map { it.section }
        )
    }

    @Test fun `automatic says when nothing fits`() {
        val rows = PackChoiceRows.build(PackChoices(emptyList(), emptyList(), emptyList()))
        assertEquals("Automatic (none found)", rows[0].label)
    }

    @Test fun `automatic says when its pick was made for another version`() {
        val rows = PackChoiceRows.build(PackChoices(emptyList(), listOf(m("b")), emptyList()))
        assertEquals("Automatic → B (made for another version, may not be accurate)", rows[0].label)
        val ambiguous = PackChoiceRows.build(PackChoices(emptyList(), listOf(m("b"), m("c")), emptyList()))
        assertEquals("Automatic (none found)", ambiguous[0].label)
    }

    @Test fun `a chosen pack that is gone shows as automatic`() {
        val rows = PackChoiceRows.build(choices)
        assertEquals("b", PackChoiceRows.selected(rows, "b"))
        assertEquals(PACK_NONE, PackChoiceRows.selected(rows, PACK_NONE))
        assertNull(PackChoiceRows.selected(rows, "gone"))
    }

    @Test fun `installed packs can be deleted, automatic and none can't`() {
        val rows = PackChoiceRows.build(choices)
        assertEquals(listOf(false, false, true, true, true), rows.map { it.deletable })
        // The seam for Plan 5: a pack the library says can't be deleted (bundled) has no Delete.
        val bundled = PackChoiceRows.build(choices, canDelete = { it.id != "b" })
        assertEquals(listOf(false, false, true, false, true), bundled.map { it.deletable })
    }
}
