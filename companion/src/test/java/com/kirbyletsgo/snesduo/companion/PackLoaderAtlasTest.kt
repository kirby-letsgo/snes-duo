package com.kirbyletsgo.snesduo.companion

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PackLoaderAtlasTest {
    private val dir: File = Files.createTempDirectory("pack").toFile()

    private fun write(path: String, text: String) {
        File(dir, path).apply { parentFile?.mkdirs() }.writeText(text)
    }

    private fun basePack() {
        write("manifest.json", """{"id":"p","formatVersion":3,"match":{"title":["X"]}}""")
        write("layout.json", """{"type":"image","src":"atlas:icons#dot"}""")
    }

    @Test
    fun loadsEveryAtlasInAssets() {
        basePack()
        write("assets/icons.atlas.json", """{"palette":{"r":"#f00"},"sprites":{"dot":["r"]}}""")
        write("assets/readme.txt", "not an atlas, ignored by the loader")
        val pack = (PackLoader.load(dir) as PackLoader.Result.Ok).pack
        assertEquals(setOf("icons"), pack.atlases.keys)
        assertEquals(1, pack.atlases.getValue("icons").sprites.getValue("dot").width)
    }

    @Test
    fun aBadAtlasIsAProblemNamingIt() {
        basePack()
        write("assets/icons.atlas.json", """{"palette":{"r":"#f00"},"sprites":{"dot":["rq"]}}""")
        val problem = (PackLoader.load(dir) as PackLoader.Result.Failed).problem
        assertEquals("assets/icons.atlas.json", problem.file)
        assertTrue(problem.message, problem.message.contains("'q'"))
    }

    /** A sheet of [count] 64x64 sprites. */
    private fun bigSheet(count: Int): String {
        val sprite = (1..PixelAtlas.MAX_SIDE).joinToString(",") { "\"" + "r".repeat(PixelAtlas.MAX_SIDE) + "\"" }
        val sprites = (1..count).joinToString(",") { "\"s$it\":[$sprite]" }
        return """{"palette":{"r":"#f00"},"sprites":{$sprites}}"""
    }

    @Test
    fun atMostEightAtlases() {
        basePack()
        for (i in 1..PixelAtlas.MAX_ATLASES) {
            write(
                "assets/a$i.atlas.json",
                """{"palette":{"r":"#f00"},"sprites":{"dot":["r"]}}"""
            )
        }
        assertEquals(PixelAtlas.MAX_ATLASES, (PackLoader.load(dir) as PackLoader.Result.Ok).pack.atlases.size)
        write("assets/a9.atlas.json", """{"palette":{"r":"#f00"},"sprites":{"dot":["r"]}}""")
        val problem = (PackLoader.load(dir) as PackLoader.Result.Failed).problem
        assertEquals("assets/a9.atlas.json", problem.file)
        assertTrue(problem.message, problem.message.contains("at most 8"))
    }

    @Test
    fun anOversizedAtlasIsRefusedBeforeReading() {
        basePack()
        val padded = """{"palette":{"r":"#f00"},"sprites":{"dot":["r"]}}""" + " ".repeat(PixelAtlas.MAX_FILE_BYTES)
        write("assets/icons.atlas.json", padded)
        val problem = (PackLoader.load(dir) as PackLoader.Result.Failed).problem
        assertEquals("assets/icons.atlas.json", problem.file)
        assertTrue(problem.message, problem.message.contains("256 KB"))
    }

    @Test
    fun thePixelBudgetCoversAllAtlases() {
        basePack()
        val perSprite = PixelAtlas.MAX_SIDE * PixelAtlas.MAX_SIDE
        val first = 40
        write("assets/a.atlas.json", bigSheet(first))
        write("assets/b.atlas.json", bigSheet(PixelAtlas.MAX_PIXELS / perSprite - first)) // exactly the budget
        assertEquals(2, (PackLoader.load(dir) as PackLoader.Result.Ok).pack.atlases.size)
        write("assets/b.atlas.json", bigSheet(PixelAtlas.MAX_PIXELS / perSprite - first + 1))
        val problem = (PackLoader.load(dir) as PackLoader.Result.Failed).problem
        assertEquals("assets/b.atlas.json", problem.file)
        assertTrue(problem.message, problem.message.contains("pixels"))
    }

    @Test
    fun aBadAtlasNameIsAProblem() {
        basePack()
        write("assets/My Icons.atlas.json", """{"palette":{"r":"#f00"},"sprites":{"dot":["r"]}}""")
        assertEquals(
            "assets/My Icons.atlas.json",
            (PackLoader.load(dir) as PackLoader.Result.Failed).problem.file
        )
    }
}
