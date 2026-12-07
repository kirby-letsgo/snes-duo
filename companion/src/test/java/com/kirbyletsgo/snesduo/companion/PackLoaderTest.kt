package com.kirbyletsgo.snesduo.companion

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PackLoaderTest {
    private val dir: File = Files.createTempDirectory("pack").toFile()

    private fun write(path: String, text: String) {
        File(dir, path).apply { parentFile?.mkdirs() }.writeText(text)
    }

    private fun manifest(extra: String = "") =
        write("manifest.json", """{"id":"p","formatVersion":3,"match":{"title":["X"]} $extra}""")

    private fun failed(): PackProblem = (PackLoader.load(dir) as PackLoader.Result.Failed).problem

    @Test
    fun loadsAValidPack() {
        manifest(""", "styles":["s.css"], "script":"main.lua"""")
        write("layout.json", """{"type":"text","text":"hi"}""")
        write("s.css", ".a { color: red; }")
        write("main.lua", "function update() return {} end")
        val pack = (PackLoader.load(dir) as PackLoader.Result.Ok).pack
        assertEquals("p", pack.manifest.id)
        assertEquals(dir, pack.dir)
        assertEquals(1, pack.styles.size)
        assertEquals("function update() return {} end", pack.script?.toString(Charsets.UTF_8))
    }

    @Test
    fun namesAMissingOrBadManifest() {
        assertEquals(PackProblem("manifest.json", "missing"), failed())
        write("manifest.json", """{"id":"p","formatVersion":1,"match":{"title":["X"]}}""")
        assertEquals("manifest.json", failed().file)
        assertTrue(failed().message.contains("formatVersion"))
    }

    @Test
    fun namesAMissingOrBadLayout() {
        manifest()
        assertEquals(PackProblem("layout.json", "missing"), failed())
        write("layout.json", """{"type":"wobble"}""")
        assertEquals("layout.json", failed().file)
        assertTrue(failed().message, failed().message.contains("wobble"))
        write("layout.json", """{"type":"tabs","tabs":[{"child":{"type":"text"}}]}""")
        assertEquals("layout.json", failed().file) // JSONException: no "title"
    }

    @Test
    fun namesAMissingStylesheetOrScript() {
        manifest(""", "styles":["gone.css"]""")
        write("layout.json", """{"type":"text","text":"hi"}""")
        assertEquals(PackProblem("gone.css", "missing"), failed())
        manifest(""", "script":"gone.lua"""")
        assertEquals(PackProblem("gone.lua", "missing"), failed())
    }

    @Test
    fun builtInStylesParseWithoutWarnings() {
        val css = File("src/main/assets/companion/default.css").readText()
        assertTrue(PackStyles.builtInFrom(css).warnings.isEmpty())
    }

    @Test
    fun deeplyNestedFilesAreProblemsNotCrashes() {
        manifest()
        val depth = 50_000
        write("layout.json", """{"type":"column","children":[""".repeat(depth) + "]}".repeat(depth))
        assertEquals("layout.json", failed().file)
        val nested = "[".repeat(depth) + "]".repeat(depth)
        write("manifest.json", """{"id":"p","formatVersion":3,"match":{"title":["X"]},"x":$nested}""")
        assertEquals("manifest.json", failed().file)
    }
}
