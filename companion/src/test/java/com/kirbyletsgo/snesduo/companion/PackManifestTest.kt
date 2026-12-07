package com.kirbyletsgo.snesduo.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PackManifestTest {
    private fun manifest(
        extra: String = "",
        match: String = """{"crc32":["6B1EE2A5"],"title":["THE LEGEND OF ZELDA"]}"""
    ) = """{"id":"demo-pack","name":"Demo","version":"1.2.0","author":"me","formatVersion":3,
            "match":$match $extra}"""

    private fun invalid(json: String): String =
        assertThrows(PackManifest.InvalidManifestException::class.java) { PackManifest.parse(json) }.message!!

    @Test
    fun parsesAFullManifest() {
        val m = PackManifest.parse(
            manifest(
                """, "permissions":["memory-write"], "tickHz":4, "layout":"ui/layout.json",
                   "styles":["a.css","b.css"], "script":"main.lua", "screen":{"width":640,"height":480}"""
            )
        )
        assertEquals("demo-pack", m.id)
        assertEquals("Demo", m.name)
        assertEquals("1.2.0", m.version)
        assertEquals("me", m.author)
        assertEquals(listOf(0x6B1EE2A5L), m.crc32s)
        assertEquals(listOf("THE LEGEND OF ZELDA"), m.titles)
        assertTrue(m.canWriteMemory)
        assertEquals(4, m.tickHz)
        assertEquals("ui/layout.json", m.layoutFile)
        assertEquals(listOf("a.css", "b.css"), m.styleFiles)
        assertEquals("main.lua", m.scriptFile)
        assertEquals(PackScreen(640f, 480f), m.screen)
    }

    @Test
    fun appliesDefaults() {
        val m = PackManifest.parse("""{"id":"p","formatVersion":3,"match":{"title":["X"]}}""")
        assertEquals("p", m.name)
        assertEquals("0.0.0", m.version)
        assertEquals("", m.author)
        assertEquals(emptySet<String>(), m.permissions)
        assertFalse(m.canWriteMemory)
        assertEquals(PackManifest.DEFAULT_TICK_HZ, m.tickHz)
        assertEquals("layout.json", m.layoutFile)
        assertEquals(emptyList<String>(), m.styleFiles)
        assertNull(m.scriptFile)
        assertEquals(PackScreen.DEFAULT, m.screen)
    }

    @Test
    fun clampsTickHz() {
        assertEquals(30, PackManifest.parse(manifest(""", "tickHz": 500""")).tickHz)
        assertEquals(1, PackManifest.parse(manifest(""", "tickHz": 0""")).tickHz)
    }

    @Test
    fun rejectsOtherFormatVersions() {
        assertTrue(invalid("""{"id":"p","formatVersion":2,"match":{"title":["X"]}}""").contains("formatVersion"))
        assertTrue(invalid("""{"id":"p","match":{"title":["X"]}}""").contains("formatVersion"))
    }

    @Test
    fun rejectsBadIdsAndJson() {
        assertTrue(invalid("""{"id":"Bad Id","formatVersion":3,"match":{"title":["X"]}}""").contains("'id'"))
        assertTrue(invalid("{nope").startsWith("Malformed JSON"))
    }

    @Test
    fun rejectsUnknownPermissions() {
        assertTrue(invalid(manifest(""", "permissions":["memory-write","network"]""")).contains("network"))
        assertTrue(invalid(manifest(""", "permissions":"memory-write"""")).contains("permissions"))
    }

    @Test
    fun rejectsMalformedMatch() {
        assertTrue(invalid("""{"id":"p","formatVersion":3}""").contains("'match'"))
        assertTrue(invalid(manifest(match = "\"x\"")).contains("'match'"))
        assertTrue(invalid(manifest(match = """{"crc32":["XYZ"]}""")).contains("match.crc32"))
        assertTrue(invalid(manifest(match = """{"crc32":"6B1EE2A5"}""")).contains("match.crc32"))
        assertTrue(invalid(manifest(match = """{"title":[3]}""")).contains("match.title"))
        assertTrue(invalid(manifest(match = """{"crc32":[],"title":[]}""")).contains("match"))
        assertTrue(invalid(manifest(match = """{"gameCode":["BPRE"]}""")).contains("match"))
    }

    @Test
    fun rejectsPathsOutsideThePack() {
        assertTrue(invalid(manifest(""", "layout":"../x.json"""")).contains("layout"))
        assertTrue(invalid(manifest(""", "script":"/etc/passwd"""")).contains("script"))
        assertTrue(invalid(manifest(""", "styles":["ok.css","a/../../b.css"]""")).contains("styles"))
    }

    @Test
    fun matchesByCrcThenTitle() {
        val m = PackManifest.parse(manifest())
        assertEquals(PackMatch.CRC, m.match(0x6B1EE2A5L, "anything"))
        assertEquals(PackMatch.TITLE, m.match(1L, "  the legend   of zelda "))
        assertEquals(PackMatch.NONE, m.match(1L, "SUPER METROID"))
        assertEquals(PackMatch.NONE, m.match(1L, ""))
    }

    @Test
    fun rejectsWronglyTypedFields() {
        assertTrue(invalid(manifest(""", "layout": 3""")).contains("'layout'"))
        assertTrue(invalid(manifest(""", "script": ["main.lua"]""")).contains("'script'"))
        assertTrue(invalid(manifest(""", "tickHz": "4"""")).contains("tickHz"))
        assertTrue(invalid(manifest(""", "styles": ["a.css", ""]""")).contains("styles"))
        assertTrue(invalid(manifest(""", "styles": ["  "]""")).contains("styles"))
    }

    @Test
    fun matchTakesTheUnsignedCrcValue() {
        val m = PackManifest.parse(manifest(match = """{"crc32":["FFFFFFFE"]}"""))
        assertEquals(PackMatch.CRC, m.match(0xFFFFFFFEL, ""))
        assertEquals(PackMatch.NONE, m.match(0xFFFFFFFE.toInt().toLong(), "")) // sign-extended: not a match
    }

    @Test
    fun writesListsTheActionsThatMayChangeTheGame() {
        val m = PackManifest.parse(manifest(""", "permissions":["memory-write"], "writes":["poke","set_item"]"""))
        assertEquals(setOf("poke", "set_item"), m.writeActions)
        assertTrue(m.mayWrite("poke"))
        assertFalse(m.mayWrite("count"))
    }

    @Test
    fun withoutWritesEveryActionMayWrite() {
        val m = PackManifest.parse(manifest(""", "permissions":["memory-write"]"""))
        assertNull(m.writeActions)
        assertTrue(m.mayWrite("anything"))
        assertFalse(PackManifest.parse(manifest()).mayWrite("anything")) // no permission
    }

    @Test
    fun badWritesAreRejected() {
        assertTrue(invalid(manifest(""", "permissions":["memory-write"], "writes":"poke"""")).contains("writes"))
        assertTrue(invalid(manifest(""", "permissions":["memory-write"], "writes":["no way"]""")).contains("no way"))
        assertTrue(invalid(manifest(""", "writes":["poke"]""")).contains("memory-write"))
    }
}
