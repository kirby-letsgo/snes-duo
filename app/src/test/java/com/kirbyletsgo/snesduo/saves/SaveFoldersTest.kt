package com.kirbyletsgo.snesduo.saves

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveFoldersTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `the battery save is named after the rom like bsnes names it`() {
        val dir = File("/saves/Game [00000001]")
        assertEquals(
            File(dir, "Chrono Trigger (USA).srm"),
            SaveFolders.batterySave(dir, File("/roms/Chrono Trigger (USA).sfc"))
        )
        assertEquals(File(dir, "a.b.srm"), SaveFolders.batterySave(dir, File("/roms/a.b.zip")))
    }

    @Test fun `creates title plus crc`() {
        val dir = SaveFolders.forGame(tmp.root, "Chrono Trigger (USA)", 0x2D206BF7L)
        assertEquals("Chrono Trigger (USA) [2D206BF7]", dir.name)
        assertTrue(dir.isDirectory)
    }

    @Test fun `finds an existing folder by crc even after a rename`() {
        val old = File(tmp.root, "Old Name [0000ABCD]").apply { mkdirs() }
        assertEquals(old, SaveFolders.forGame(tmp.root, "New Name", 0xABCDL))
        assertEquals(1, tmp.root.list()!!.size)
    }

    @Test fun `crc match ignores hex case`() {
        val old = File(tmp.root, "Game [0000abcd]").apply { mkdirs() }
        assertEquals(old, SaveFolders.forGame(tmp.root, "Game", 0xABCDL))
    }

    @Test fun `unsafe characters are replaced and long titles cut`() {
        val dir = SaveFolders.forGame(tmp.root, "A/B:C*D?" + "x".repeat(100), 1L)
        assertTrue(dir.name.startsWith("A_B_C_D_"))
        assertEquals(80 + " [00000001]".length, dir.name.length)
    }

    @Test fun `blank title still gets a name`() {
        assertEquals("Game [00000001]", SaveFolders.forGame(tmp.root, "  ", 1L).name)
    }

    @Test fun `several matches prefer the exact title name`() {
        File(tmp.root, "Aaa [00000001]").mkdirs()
        val exact = File(tmp.root, "Game [00000001]").apply { mkdirs() }
        assertEquals(exact, SaveFolders.forGame(tmp.root, "Game", 1L))
    }

    @Test fun `several matches without an exact one pick the first by name`() {
        File(tmp.root, "Zzz [00000001]").mkdirs()
        val first = File(tmp.root, "Bbb [00000001]").apply { mkdirs() }
        assertEquals(first, SaveFolders.forGame(tmp.root, "Game", 1L))
    }

    @Test fun `truncation never splits a surrogate pair`() {
        val name = SaveFolders.safeName("x".repeat(79) + "\uD83D\uDE00tail")
        assertEquals("x".repeat(79), name)
    }

    @Test fun `spaces collapse and control characters go`() {
        assertEquals("A B C", SaveFolders.safeName("A  \u0007B\t  C"))
    }

    @Test fun `find creates nothing when the game has no folder`() {
        assertEquals(null, SaveFolders.find(tmp.root, "Game", 1L))
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun `find returns the folder forGame uses`() {
        File(tmp.root, "Aaa [00000001]").mkdirs()
        val exact = File(tmp.root, "Game [00000001]").apply { mkdirs() }
        assertEquals(exact, SaveFolders.find(tmp.root, "Game", 1L))
        assertEquals(SaveFolders.forGame(tmp.root, "Game", 1L), SaveFolders.find(tmp.root, "Game", 1L))
    }

    @Test fun `a library game's battery save and states sit in its folder`() {
        val dir = File("/saves/Game [00000001]")
        assertEquals(File(dir, "game.srm"), SaveFolders.libraryBatterySave(dir))
        assertEquals(File(dir, "states"), SaveFolders.statesDir(dir))
    }
}
