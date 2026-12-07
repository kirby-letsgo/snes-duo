package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.companion.PackInstaller
import com.kirbyletsgo.snesduo.companion.PackProblem
import com.kirbyletsgo.snesduo.companion.runtime.CartMap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackLibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val library by lazy {
        PackLibrary(File(tmp.root, "packs"), File(tmp.root, "data"), File(tmp.root, "cache"), maxZipBytes = 4_096)
    }

    private fun pack(
        id: String,
        match: String,
        script: String? = "function update() return {} end",
        layout: String = """{"type":"text","text":"x"}"""
    ) {
        val dir = File(tmp.root, "packs/$id").apply { mkdirs() }
        val scriptField = if (script != null) ""","script":"main.lua"""" else ""
        File(
            dir,
            "manifest.json"
        ).writeText(
            """{"id":"$id","name":"${id.uppercase()}","formatVersion":3,"tickHz":5,"match":$match$scriptField}"""
        )
        File(dir, "layout.json").writeText(layout)
        script?.let { File(dir, "main.lua").writeText(it) }
    }

    private fun game(choice: String?) = CompanionGame(0xABCDL, "Game", "SUPER GAME", CartMap.HIROM, choice)

    @Test fun `resolves automatic, none, explicit and missing choices`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        pack("other", """{"title":["ELSE"]}""")
        assertEquals("exact", library.resolve(null, 0xABCDL, "SUPER GAME")?.id)
        assertNull(library.resolve(PACK_NONE, 0xABCDL, "SUPER GAME"))
        assertEquals("other", library.resolve("other", 0xABCDL, "SUPER GAME")?.id)
        // A chosen pack that was removed falls back to automatic (what the chooser shows as selected).
        assertEquals("exact", library.resolve("gone", 0xABCDL, "SUPER GAME")?.id)
        assertNull(library.resolve("gone", 0x1234L, "SUPER GAME"))
    }

    @Test fun `prepares a ready pack with its script, cart map and store`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        library.writeStore("exact", 0xABCDL, """{"best":7}""")
        val ready = library.prepare(game(null)) as PreparedPack.Ready
        val runtime = ready.runtime!!
        assertEquals("exact", runtime.id)
        assertEquals(5, runtime.tickHz)
        assertEquals(CartMap.HIROM, runtime.cartMap)
        assertEquals(mapOf("best" to 7L), runtime.store)
        assertEquals("function update() return {} end", String(runtime.source))
    }

    @Test fun `a pack without a script has no runtime`() {
        pack("static", """{"crc32":["0000ABCD"]}""", script = null)
        assertNull((library.prepare(game(null)) as PreparedPack.Ready).runtime)
    }

    @Test fun `problems and missing packs are reported`() {
        assertEquals(PreparedPack.None, library.prepare(game(null)))
        pack("broken", """{"crc32":["0000ABCD"]}""", layout = """{"type":"wobble"}""")
        val problem = library.prepare(game(null)) as PreparedPack.Problem
        assertEquals("BROKEN", problem.packName)
        assertEquals("layout.json", problem.problem.file)
    }

    @Test fun `store files round-trip and a corrupt one reads as empty`() {
        library.writeStore("p", 1L, """{"a":"b"}""")
        assertEquals(File(tmp.root, "data/p/00000001.json"), library.storeFile("p", 1L))
        assertEquals(mapOf("a" to "b"), library.readStore("p", 1L))
        library.storeFile("p", 1L).writeText("{")
        assertEquals(emptyMap<String, Any?>(), library.readStore("p", 1L))
        assertEquals(emptyMap<String, Any?>(), library.readStore("q", 2L))
    }

    private fun zip(vararg entries: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zos ->
            for ((name, text) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(text.toByteArray())
                zos.closeEntry()
            }
        }
    }.toByteArray()

    @Test fun `imports a zip from a stream and refuses huge files`() {
        val ok = zip(
            "manifest.json" to """{"id":"imp","formatVersion":3,"match":{"title":["X"]}}""",
            "layout.json" to """{"type":"text","text":"x"}"""
        )
        assertEquals("imp", library.import { ok.inputStream() }.id)
        assertTrue(File(tmp.root, "packs/imp/manifest.json").isFile)
        val huge = ByteArray(5_000)
        val e = assertThrows(PackInstaller.InstallException::class.java) { library.import { huge.inputStream() } }
        assertTrue(e.message!!.contains("larger"))
        assertThrows(PackInstaller.InstallException::class.java) { library.import { null } }
        assertEquals(emptyList<String>(), File(tmp.root, "cache").list()!!.toList())
    }

    @Test fun `the fingerprint changes with any file of the pack`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        val first = library.fingerprint("exact")!!
        assertEquals(first, library.fingerprint("exact"))
        File(tmp.root, "packs/exact/main.lua").writeText("function update() return {a=1} end")
        val second = library.fingerprint("exact")!!
        assertTrue(first != second)
        File(tmp.root, "packs/exact/assets").mkdirs()
        File(tmp.root, "packs/exact/assets/x.png").writeText("png")
        assertTrue(second != library.fingerprint("exact"))
        assertNull(library.fingerprint("gone"))
        assertNull(library.fingerprint("../escape"))
    }

    @Test fun `file contents containing separators can't make two packs collide`() {
        val a = File(tmp.root, "a").apply { mkdirs() }
        File(a, "a").writeText("x\u0000b\u0000y")
        val b = File(tmp.root, "b").apply { mkdirs() }
        File(b, "a").writeText("x")
        File(b, "b").writeText("y")
        assertTrue(PackLibrary.fingerprintDir(a)!! != PackLibrary.fingerprintDir(b)!!)
    }

    @Test fun `symlinks in a pack are not followed`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        val outside = File(tmp.root, "outside.txt").apply { writeText("one") }
        val before = library.fingerprint("exact")
        Files.createSymbolicLink(File(tmp.root, "packs/exact/link.txt").toPath(), outside.toPath())
        val outsideDir = File(tmp.root, "outsideDir").apply { mkdirs() }
        File(outsideDir, "f").writeText("one")
        Files.createSymbolicLink(File(tmp.root, "packs/exact/linkdir").toPath(), outsideDir.toPath())
        assertEquals(before, library.fingerprint("exact"))
        outside.writeText("two")
        File(outsideDir, "f").writeText("two")
        assertEquals(before, library.fingerprint("exact"))
    }

    @Test fun `fingerprinting first cleans up an interrupted install`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        val packs = File(tmp.root, "packs")
        val kept = File(packs, "exact").renameTo(File(packs, ".old-123"))
        assertTrue(kept)
        assertEquals(64, library.fingerprint("exact")?.length)
    }

    @Test fun `delete removes the pack and keeps its store data`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        library.writeStore("exact", 0xABCDL, """{"best":7}""")
        assertTrue(library.delete("exact"))
        assertNull(library.byId("exact"))
        assertEquals(PreparedPack.None, library.prepare(game(null)))
        assertEquals(mapOf("best" to 7L), library.readStore("exact", 0xABCDL))
        assertEquals(false, library.delete("exact"))
    }

    /** How an install replaces a file: a new file renamed over the old one (never an in-place write). */
    private fun replace(file: File, text: String) {
        val next = File(file.path + ".new").apply { writeText(text) }
        assertTrue(next.renameTo(file))
    }

    @Test fun `a running game uses its own copy of the pack, fixed when it was prepared`() {
        pack("exact", """{"crc32":["0000ABCD"]}""", script = "local m = pack.require('mod')")
        File(tmp.root, "packs/exact/mod.lua").writeText("return 1")
        val ready = library.prepare(game(null)) as PreparedPack.Ready
        val copy = ready.copy
        assertEquals(copy, ready.runtime!!.dir)
        assertTrue(copy.path.startsWith(File(tmp.root, "cache/running").path))
        assertEquals(copy, ready.pack.dir)
        replace(File(tmp.root, "packs/exact/mod.lua"), "return 2") // reinstalled after prepare
        assertEquals("return 1", File(copy, "mod.lua").readText())
        assertEquals(PackLibrary.fingerprintDir(copy), ready.fingerprint)
        assertTrue(ready.fingerprint != library.fingerprint("exact"))
        // Released, the copy goes at the next prepare; the new one has the new code.
        library.release(copy)
        val next = library.prepare(game(null)) as PreparedPack.Ready
        assertTrue(!copy.exists())
        assertEquals("return 2", File(next.copy, "mod.lua").readText())
    }

    @Test fun `copies a live session uses are never swept`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        val first = (library.prepare(game(null)) as PreparedPack.Ready).copy
        val second = (library.prepare(game(null)) as PreparedPack.Ready).copy
        assertTrue(first.isDirectory)
        assertTrue(second.isDirectory)
        library.release(first)
        library.sweep()
        assertTrue(!first.exists())
        assertTrue(second.isDirectory)
    }

    @Test fun `the start-up sweep removes every copy left from an earlier run`() {
        val leftover = File(tmp.root, "cache/running/exact-old").apply { mkdirs() }
        File(leftover, "main.lua").writeText("x")
        library.sweep()
        assertTrue(!leftover.exists())
    }

    @Test fun `files are hard-linked when possible, else copied`() {
        val from = File(tmp.root, "a.txt").apply { writeText("one") }
        val linked = File(tmp.root, "linked.txt")
        PackLibrary.linkOrCopy(from, linked)
        assertTrue(Files.isSameFile(from.toPath(), linked.toPath()) || linked.readText() == "one")
        val copied = File(tmp.root, "copied.txt")
        PackLibrary.linkOrCopy(from, copied) { _, _ -> throw IOException("cross-device") }
        assertEquals("one", copied.readText())
        assertTrue(!Files.isSameFile(from.toPath(), copied.toPath()))
    }

    @Test fun `a copy that fails is a problem card naming why`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        val failing = PackLibrary(
            File(tmp.root, "packs"),
            File(tmp.root, "data"),
            File(tmp.root, "cache"),
            placeFile = { _, _ -> throw IOException("No space left on device") }
        )
        val problem = failing.prepare(game(null)) as PreparedPack.Problem
        assertEquals("EXACT", problem.packName)
        assertTrue(problem.problem.message, problem.problem.message.contains("No space left on device"))
        assertEquals(emptyList<String>(), File(tmp.root, "cache/running").list().orEmpty().toList())
    }

    @Test fun `the copy skips symlinks`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        val outside = File(tmp.root, "secret.txt").apply { writeText("x") }
        Files.createSymbolicLink(File(tmp.root, "packs/exact/link.txt").toPath(), outside.toPath())
        val ready = library.prepare(game(null)) as PreparedPack.Ready
        assertTrue(!File(ready.pack.dir, "link.txt").exists())
    }

    @Test fun `a chosen pack that exists but is broken shows its problem instead of falling back`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        File(tmp.root, "packs/chosen").mkdirs()
        File(tmp.root, "packs/chosen/manifest.json").writeText("{ not json")
        val problem = library.prepare(game("chosen")) as PreparedPack.Problem
        assertEquals("chosen", problem.packName)
        assertEquals("manifest.json", problem.problem.file)
        // Truly gone: automatic.
        assertEquals("exact", (library.prepare(game("gone")) as PreparedPack.Ready).pack.manifest.id)
    }

    @Test fun `a pack folder that is gone when copied is no pack, not a problem card`() {
        assertEquals(PackLibrary.Snapshot.Gone, library.snapshot("missing"))
    }

    @Test fun `a sole title match is used automatically and says so`() {
        pack("titled", """{"title":["SUPER GAME"]}""")
        val ready = library.prepare(game(null)) as PreparedPack.Ready
        assertEquals("titled", ready.pack.manifest.id)
        assertTrue(ready.byTitle)
        // Chosen by the player, it's their call: no note.
        assertEquals(false, (library.prepare(game("titled")) as PreparedPack.Ready).byTitle)
        // A chosen pack that's gone falls back to the automatic title match: the note shows.
        assertTrue((library.prepare(game("gone")) as PreparedPack.Ready).byTitle)
        pack("titled2", """{"title":["SUPER GAME"]}""")
        assertEquals(PreparedPack.None, library.prepare(game(null)))
    }

    @Test fun `problem type is the loader's`() {
        assertEquals(PackProblem("a", "b"), PreparedPack.Problem("n", PackProblem("a", "b")).problem)
    }

    @Test fun `choicesFor and byId read the installed packs`() {
        pack("exact", """{"crc32":["0000ABCD"]}""")
        pack("title", """{"title":["SUPER GAME"]}""")
        pack("other", """{"title":["ELSE"]}""")
        val choices = library.choicesFor(0xABCDL, "SUPER GAME")
        assertEquals(listOf("exact"), choices.exact.map { it.id })
        assertEquals(listOf("title"), choices.mayWork.map { it.id })
        assertEquals(listOf("other"), choices.others.map { it.id })
        assertEquals("TITLE", library.byId("title")?.name)
        assertNull(library.byId("gone"))
    }
}
