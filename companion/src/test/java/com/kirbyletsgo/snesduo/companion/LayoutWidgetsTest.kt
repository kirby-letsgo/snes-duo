package com.kirbyletsgo.snesduo.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutWidgetsTest {
    private fun refused(json: String): String =
        assertThrows(LayoutParser.InvalidLayoutException::class.java) { LayoutParser.parse(json) }.message!!

    @Test
    fun parsesPips() {
        val pips = LayoutParser.parse(
            """{"type":"pips","value":"${'$'}hp","maxKey":"${'$'}hpMax","per":8,"icon":"atlas:i#heart",
               "iconEmpty":"asset:empty.png","class":"hearts"}"""
        ) as Widget.Pips
        assertEquals("hp", pips.valueKey)
        assertEquals("hpMax", pips.maxKey)
        assertEquals(8, pips.per)
        assertEquals("atlas:i#heart", pips.icon)
        assertNull(pips.iconPart)
        assertEquals("asset:empty.png", pips.iconEmpty)
        assertEquals(setOf("hearts"), pips.meta.classes)
        val plain = LayoutParser.parse("""{"type":"pips","value":"${'$'}n","max":5}""") as Widget.Pips
        assertEquals(5, plain.max)
        assertEquals(1, plain.per)
    }

    @Test
    fun refusesBadPips() {
        assertTrue(refused("""{"type":"pips","max":3}""").contains("value"))
        assertTrue(refused("""{"type":"pips","value":"${'$'}n","per":0}""").contains("per"))
        assertTrue(refused("""{"type":"pips","value":"${'$'}n","icon":"http://x"}""").contains("icon"))
    }

    @Test
    fun parsesCells() {
        val cells = LayoutParser.parse(
            """{"type":"cells","value":"${'$'}map","columns":4,"palette":{"1":"#ff0000","2":"transparent"}}"""
        ) as Widget.Cells
        assertEquals("map", cells.valueKey)
        assertEquals(4, cells.columns)
        assertEquals(mapOf('1' to 0xFFFF0000.toInt(), '2' to 0), cells.palette)
    }

    @Test
    fun refusesBadCells() {
        assertTrue(refused("""{"type":"cells","columns":4,"palette":{}}""").contains("value"))
        assertTrue(refused("""{"type":"cells","value":"${'$'}m","columns":0,"palette":{}}""").contains("columns"))
        assertTrue(refused("""{"type":"cells","value":"${'$'}m","columns":2}""").contains("palette"))
        val cells = """{"type":"cells","value":"${'$'}m","columns":2,"""
        assertTrue(refused("""$cells"palette":{"ab":"#000"}}""").contains("one character"))
        assertTrue(refused("""$cells"palette":{"a":"nope"}}""").contains("colour"))
    }

    fun parsesListKeys() {
        val keyed = LayoutParser.parse(
            """{"type":"list","items":"${'$'}xs","key":"${'$'}id","template":{"type":"text","text":"{id}"}}"""
        ) as Widget.ItemList
        assertEquals("id", keyed.key)
        val plain =
            LayoutParser.parse("""{"type":"list","items":"${'$'}xs","template":{"type":"text"}}""") as Widget.ItemList
        assertNull(plain.key)
    }
}
