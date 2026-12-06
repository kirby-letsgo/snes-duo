package com.kirbyletsgo.snesduo.saves

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveFoldersTest {
    @get:Rule val tmp = TemporaryFolder()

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
}
