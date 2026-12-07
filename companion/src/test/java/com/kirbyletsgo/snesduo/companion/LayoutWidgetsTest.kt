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
}
