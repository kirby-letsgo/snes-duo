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
