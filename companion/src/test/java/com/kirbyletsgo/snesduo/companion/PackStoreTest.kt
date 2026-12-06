package com.kirbyletsgo.snesduo.companion

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackStoreTest {
    private val dir: File = Files.createTempDirectory("packs").toFile()

    private fun pack(id: String, name: String, match: String) {
        File(dir, id).mkdirs()
        File(dir, "$id/manifest.json").writeText(
            """{"id":"$id","name":"$name","formatVersion":3,"match":$match}"""
        )
    }

    @Test
    fun listsValidPacksByName() {
        pack("b-pack", "Beta", """{"title":["X"]}""")
        pack("a-pack", "alpha", """{"title":["X"]}""")
        File(dir, "broken").mkdirs()
        File(dir, "broken/manifest.json").writeText("{")
        File(dir, ".tmp-123").mkdirs()
        File(dir, "renamed").mkdirs()
        File(dir, "renamed/manifest.json").writeText(
            """{"id":"zzz","name":"Z","formatVersion":3,"match":{"title":["X"]}}"""
        )
        assertEquals(listOf("a-pack", "b-pack"), PackStore(dir).list().map { it.id })
    }

    @Test
    fun findsByIdButNeverOutsideTheFolder() {
        pack("a-pack", "A", """{"title":["X"]}""")
        val store = PackStore(dir)
        assertEquals("A", store.byId("a-pack")?.name)
        assertNull(store.byId("../a-pack"))
        assertNull(store.byId("missing"))
        assertEquals(File(dir, "a-pack"), store.dir("a-pack"))
    }

    @Test
    fun groupsPacksForAGame() {
        pack("exact", "Exact", """{"crc32":["0000ABCD"]}""")
        pack("titled", "Titled", """{"title":["SUPER GAME"]}""")
        pack("other", "Other", """{"title":["ELSE"]}""")
        val choices = PackStore(dir).forGame(0xABCDL, "Super Game")
        assertEquals(listOf("exact"), choices.exact.map { it.id })
        assertEquals(listOf("titled"), choices.mayWork.map { it.id })
        assertEquals(listOf("other"), choices.others.map { it.id })
        assertEquals("exact", choices.automatic?.id)
    }

    @Test
    fun noAutomaticPackWithoutAnExactMatch() {
        pack("titled", "Titled", """{"title":["SUPER GAME"]}""")
        assertNull(PackStore(dir).forGame(1L, "SUPER GAME").automatic)
    }

    @Test
    fun missingFolderMeansNoPacks() {
        assertEquals(emptyList<PackManifest>(), PackStore(File(dir, "nope")).list())
    }

    @Test
    fun firstReadCleansUpAfterAnInterruptedInstall() {
        pack("a-pack", "A", """{"title":["X"]}""")
        File(dir, ".tmp-dead").mkdirs()
        File(dir, ".old-1").mkdirs()
        File(dir, ".old-1/manifest.json").writeText("""{"id":"b-pack","formatVersion":3,"match":{"title":["X"]}}""")
        assertEquals(listOf("a-pack", "b-pack"), PackStore(dir).list().map { it.id })
        assertEquals(setOf("a-pack", "b-pack"), dir.list()!!.toSet())
    }
}
