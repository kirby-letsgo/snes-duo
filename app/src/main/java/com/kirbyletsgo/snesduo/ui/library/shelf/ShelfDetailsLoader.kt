package com.kirbyletsgo.snesduo.ui.library.shelf

import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.packs.PACK_NONE
import com.kirbyletsgo.snesduo.packs.PackLibrary
import com.kirbyletsgo.snesduo.saves.SaveFolders
import com.kirbyletsgo.snesduo.saves.StateSlots
import java.io.File

/**
 * Reads what the panel shows beyond the library row: the battery save's time and the newest save state (from the
 * game's save folder; nothing is created) and which companion pack the game gets. Does file IO: call off the main
 * thread.
 */
class ShelfDetailsLoader(private val savesRoot: File, private val packs: PackLibrary) {
    /** [packChoice]: game_settings.packId (null = automatic, [PACK_NONE] = none). */
    fun load(game: GameEntity, packChoice: String?): ShelfDetails {
        val dir = SaveFolders.find(savesRoot, game.title, game.crc32)
        return ShelfDetails(
            batterySavedAt = dir?.let(SaveFolders::libraryBatterySave)?.takeIf { it.isFile }?.lastModified(),
            newestState = dir?.let(::newestState),
            pack = packStatus(game, packChoice)
        )
    }

    /** Mirrors [com.kirbyletsgo.snesduo.packs.PackLibrary.resolve], also saying how the pack was picked. */
    fun packStatus(game: GameEntity, choice: String?): PackStatus {
        if (choice == PACK_NONE) return PackStatus.Off
        if (choice != null) packs.byId(choice)?.let { return PackStatus.Chosen(it.name) }
        val choices = packs.choicesFor(game.crc32, game.headerTitle)
        val pick = choices.automatic ?: return PackStatus.NoneAvailable
        return PackStatus.Automatic(pick.name, otherVersion = choices.automaticByTitle)
    }

    private fun newestState(dir: File): NewestState? = StateSlots(SaveFolders.statesDir(dir)).list()
        .mapNotNull { slot -> slot.savedAt?.let { NewestState(slot.slot, it) } }
        .maxByOrNull { it.savedAt }
}
