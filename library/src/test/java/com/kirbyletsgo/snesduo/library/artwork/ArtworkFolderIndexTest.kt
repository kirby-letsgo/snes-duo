package com.kirbyletsgo.snesduo.library.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtworkFolderIndexTest {
    private fun image(path: String): ArtworkImage {
        val parts = path.split('/')
        return ArtworkImage(parts.dropLast(1), parts.last(), "art/$path")
    }

    private fun index(vararg paths: String) = ArtworkFolderIndex(paths.map(::image))

    private fun ArtworkImage?.path() = this?.let { (it.dirs + it.fileName).joinToString("/") }

    @Test fun `a zipped rom matches by the rom inside the zip`() {
        val idx = index("Named_Boxarts/Chrono Trigger (USA).png", "Named_Boxarts/Other.png")
        val hit = idx.match(listOf("ct.zip", "Chrono Trigger (USA).sfc"), "CHRONO TRIGGER", 0x2D206BF7)
        assertEquals("Named_Boxarts/Chrono Trigger (USA).png", hit.path())
    }

    @Test fun `a zipped rom matches by the zip's own name`() {
        val idx = index("covers/Chrono Trigger (USA).JPG")
        val hit = idx.match(listOf("Chrono Trigger (USA).zip", "ct.sfc"), "CHRONO TRIGGER", 1)
        assertEquals("covers/Chrono Trigger (USA).JPG", hit.path())
    }

    @Test fun `webp and jpeg count, other files and media folders don't`() {
        assertEquals("A.webp", index("A.webp").match(listOf("A.sfc"), "", 1).path())
        assertEquals("A.jpeg", index("A.jpeg").match(listOf("A.sfc"), "", 1).path())
        assertNull(index("A.txt", "A.gif").match(listOf("A.sfc"), "", 1))
        assertNull(index("screenshots/A.png", "Named_Snaps/A.png").match(listOf("A.sfc"), "", 1))
    }

    @Test fun `RetroArch's escaped names match`() {
        val idx = index("Named_Boxarts/Q_bert's Qubes (USA).png")
        assertEquals(
            "Named_Boxarts/Q_bert's Qubes (USA).png",
            idx.match(listOf("Q*bert's Qubes (USA).sfc"), "", 1).path()
        )
    }

    @Test fun `among equal names the first path wins`() {
        val idx = index("snes/covers/Tetris.png", "covers/Tetris.png", "snes/screenshots/Tetris.png")
        assertEquals("covers/Tetris.png", idx.match(listOf("Tetris.sfc"), "", 1).path())
    }

    @Test fun `the header title matches when exactly one image has it, tags ignored`() {
        val one = index("Chrono Trigger (USA).png")
        assertEquals("Chrono Trigger (USA).png", one.match(listOf("ct.sfc"), "CHRONO TRIGGER", 1).path())
        val two = index("Chrono Trigger (USA).png", "Chrono Trigger (Japan).png", "1B8A9625.png")
        assertEquals("1B8A9625.png", two.match(listOf("ct.sfc"), "CHRONO TRIGGER", 0x1B8A9625).path())
    }

    @Test fun `nothing matches`() {
        assertNull(index("Zelda.png").match(listOf("ct.zip", "ct.sfc"), "CHRONO TRIGGER", 5))
    }
}
