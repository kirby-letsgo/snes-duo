package com.kirbyletsgo.snesduo.ui.library

import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.ScanErrorEntity
import com.kirbyletsgo.snesduo.library.scan.ScanSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryItemsTest {
    private fun game(crc: Long, title: String, chip: String? = null) = GameEntity(
        crc32 = crc, title = title, headerTitle = title.uppercase(), country = "USA", video = "NTSC",
        mapMode = "LOROM", chip = chip, sramBytes = 8192, battery = true, fileUri = "f/$title.sfc",
        fileName = "$title.sfc", folderUri = "f", sizeBytes = 0x80000, lastModified = 1L
    )

    @Test fun `games and unreadable files are merged and sorted by title`() {
        val items = LibraryItems.build(
            listOf(game(1, "zelda"), game(2, "Axelay")),
            listOf(ScanErrorEntity("f/Broken.sfc", "Broken.sfc", "f", "bad", 1, 1))
        )
        assertEquals(listOf("Axelay", "Broken", "zelda"), items.map { it.title })
        assertEquals("error:f/Broken.sfc", items[1].key)
        assertEquals("game:2", items[0].key)
    }

    @Test fun `subtitle shows region and chip`() {
        assertEquals("USA · SA-1", LibraryItem.Game(game(1, "Mario RPG", chip = "SA-1")).subtitle)
        assertEquals("USA", LibraryItem.Game(game(1, "Zelda")).subtitle)
    }

    @Test fun `scan messages`() {
        assertNull(LibraryItems.scanMessage(ScanSummary(added = 3)))
        assertEquals("1 file couldn't be read", LibraryItems.scanMessage(ScanSummary(failed = 1)))
        val names = mapOf("f" to "Roms", "g" to "SD card")
        assertEquals(
            "Couldn't open the ROM folder “Roms”. In Folders, remove it and add it again. 2 files couldn't be read",
            LibraryItems.scanMessage(ScanSummary(failed = 2, unreachableFolders = listOf("f")), names::getValue)
        )
        assertEquals(
            "Couldn't open the ROM folders “Roms”, “SD card”. In Folders, remove them and add them again",
            LibraryItems.scanMessage(ScanSummary(unreachableFolders = listOf("f", "g")), names::getValue)
        )
    }

    @Test fun `game info lines`() {
        val info = LibraryItems.info(game(0x2D206BF7L, "Chrono", chip = null)).toMap()
        assertEquals("2D206BF7", info["CRC32"])
        assertEquals("8 KiB, battery", info["Save RAM"])
        assertEquals("None", info["Chip"])
        assertEquals("USA (NTSC)", info["Region"])
        assertEquals("512 KiB", info["Size"])
    }

    @Test fun `on two screens a tap selects first, and plays the selected or focused card`() {
        val two = TapMode(selectsFirst = true, selectedKey = "game:1")
        assertTrue(two.plays("game:1", focused = false))
        assertFalse(two.plays("game:2", focused = false))
        assertTrue(two.plays("game:2", focused = true)) // controller A on the focused card
        assertTrue(TapMode().plays("game:2", focused = false)) // one screen: every tap plays
    }
}
