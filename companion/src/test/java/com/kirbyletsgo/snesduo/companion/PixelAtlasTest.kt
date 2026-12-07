package com.kirbyletsgo.snesduo.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelAtlasTest {
    private val good = """{"palette":{".":"transparent","r":"#ff0000","w":"#fff"},
        "sprites":{"dot":["r.","rw"],"bar":["rrr"]}}"""

    private fun refused(json: String): String =
        assertThrows(PixelAtlas.InvalidAtlasException::class.java) { PixelAtlas.parse(json) }.message!!

    @Test
    fun parsesSpritesIntoPixels() {
        val atlas = PixelAtlas.parse(good)
        assertEquals(setOf("bar", "dot"), atlas.sprites.keys)
        val dot = atlas.sprites.getValue("dot")
        assertEquals(2, dot.width)
        assertEquals(2, dot.height)
        assertEquals(0xFFFF0000.toInt(), dot[0, 0])
        assertEquals(0, dot[1, 0])
        assertEquals(0xFFFFFFFF.toInt(), dot[1, 1])
        assertEquals(PixelImage(3, 1, IntArray(3) { 0xFFFF0000.toInt() }), atlas.sprites.getValue("bar"))
    }

    @Test
    fun refusesBadSheets() {
        assertTrue(refused("nope").contains("Malformed"))
        assertTrue(refused("""{"sprites":{"a":["x"]}}""").contains("palette"))
        assertTrue(refused("""{"palette":{"xy":"#000"},"sprites":{"a":["x"]}}""").contains("one character"))
        assertTrue(refused("""{"palette":{"x":"blurple"},"sprites":{"a":["x"]}}""").contains("not a colour"))
        assertTrue(refused("""{"palette":{"x":"#000"},"sprites":{}}""").contains("empty"))
        assertTrue(refused("""{"palette":{"x":"#000"},"sprites":{"A":["x"]}}""").contains("sprite name"))
        assertTrue(refused("""{"palette":{"x":"#000"},"sprites":{"a":["xx","x"]}}""").contains("row 2"))
        assertTrue(refused("""{"palette":{"x":"#000"},"sprites":{"a":["xq"]}}""").contains("'q'"))
        val wide = "x".repeat(PixelAtlas.MAX_SIDE + 1)
        assertTrue(refused("""{"palette":{"x":"#000"},"sprites":{"a":["$wide"]}}""").contains("1-64"))
    }

    @Test
    fun parsesAtlasReferences() {
        assertEquals("icons" to "heart-half", AtlasRef.parse("atlas:icons#heart-half"))
        assertNull(AtlasRef.parse("asset:icons.png"))
        assertNull(AtlasRef.parse("atlas:icons"))
        assertNull(AtlasRef.parse("atlas:Icons#heart"))
        assertNull(AtlasRef.parse("atlas:icons#a#b"))
    }
}
