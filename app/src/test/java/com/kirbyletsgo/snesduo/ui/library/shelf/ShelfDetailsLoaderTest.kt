package com.kirbyletsgo.snesduo.ui.library.shelf

import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.packs.PACK_NONE
import com.kirbyletsgo.snesduo.packs.PackLibrary
import com.kirbyletsgo.snesduo.saves.SaveFolders
import com.kirbyletsgo.snesduo.saves.StateSlots
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShelfDetailsLoaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val saves by lazy { tmp.newFolder("saves") }
    private val packsDir by lazy { tmp.newFolder("packs") }
    private val loader by lazy {
        ShelfDetailsLoader(saves, PackLibrary(packsDir, tmp.newFolder("data"), tmp.newFolder("cache")))
    }
    private val game = GameEntity(
        crc32 = 1, title = "Game", headerTitle = "GAME TITLE", country = "USA", video = "NTSC", mapMode = "LOROM",
        chip = null, sramBytes = 8192, battery = true, fileUri = "u", fileName = "g.sfc", folderUri = "f",
        sizeBytes = 1, lastModified = 0
    )

    private fun install(id: String, name: String, match: String) {
        File(packsDir, id).apply { mkdirs() }.resolve("manifest.json").writeText(
            """{"id":"$id","name":"$name","version":"1.0","formatVersion":3,"match":$match}"""
        )
    }

    @Test fun `a game without a save folder has no times and gets none created`() {
        val details = loader.load(game, packChoice = null)
        assertEquals(null, details.batterySavedAt)
        assertEquals(null, details.newestState)
        assertFalse(File(saves, "Game [00000001]").exists())
    }

    @Test fun `battery save time and the newest state come from the game's folder`() {
        val dir = SaveFolders.forGame(saves, "Game", 1)
        SaveFolders.libraryBatterySave(dir).apply { writeBytes(ByteArray(8)) }.setLastModified(1_700_000_000_000)
        val slots = StateSlots(SaveFolders.statesDir(dir))
        slots.write(2, byteArrayOf(1), savedAt = 1_700_000_100_000)
        slots.write(5, byteArrayOf(2), savedAt = 1_700_000_200_000)
        val details = loader.load(game, packChoice = null)
        assertEquals(1_700_000_000_000, details.batterySavedAt)
        assertEquals(NewestState(5, 1_700_000_200_000), details.newestState)
    }

    @Test fun `pack status follows the stored choice like PackLibrary resolve`() {
        assertEquals(PackStatus.NoneAvailable, loader.packStatus(game, null))
        install("other", "Other", """{"crc32":["00000002"]}""")
        assertEquals(PackStatus.Chosen("Other"), loader.packStatus(game, "other"))
        assertEquals(PackStatus.Off, loader.packStatus(game, PACK_NONE))
        install("made", "Made For It", """{"crc32":["00000001"]}""")
        assertEquals(PackStatus.Automatic("Made For It"), loader.packStatus(game, null))
        // A chosen pack that was removed falls back to automatic, as the chooser shows it.
        assertEquals(PackStatus.Automatic("Made For It"), loader.packStatus(game, "gone"))
    }

    @Test fun `a sole header-title match is automatic for another version`() {
        install("title", "By Title", """{"title":["GAME TITLE"]}""")
        assertEquals(PackStatus.Automatic("By Title", otherVersion = true), loader.packStatus(game, null))
    }
}
