package com.kirbyletsgo.snesduo.ui.library

import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.ScanErrorEntity
import com.kirbyletsgo.snesduo.library.rom.RomFiles
import com.kirbyletsgo.snesduo.library.scan.ScanSummary
import java.util.Locale

/** One cartridge in the library grid. */
sealed interface LibraryItem {
    val key: String
    val title: String
    val subtitle: String

    data class Game(val game: GameEntity) : LibraryItem {
        override val key: String get() = "game:${game.crc32}"
        override val title: String get() = game.title
        override val subtitle: String get() = listOfNotNull(game.country, game.chip).joinToString(" · ")
    }

    data class Unreadable(val error: ScanErrorEntity) : LibraryItem {
        override val key: String get() = "error:${error.fileUri}"
        override val title: String get() = RomFiles.titleFromFileName(error.fileName)
        override val subtitle: String get() = "Can't be played"
    }
}

/** Pure helpers behind the library screens. */
object LibraryItems {
    fun build(games: List<GameEntity>, errors: List<ScanErrorEntity>): List<LibraryItem> =
        (games.map { LibraryItem.Game(it) } + errors.map { LibraryItem.Unreadable(it) })
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

    /**
     * What a scan should tell the player, or null when nothing went wrong. [folderName] names a folder by its URI (as
     * the Folders page lists it).
     */
    fun scanMessage(summary: ScanSummary, folderName: (String) -> String = { it }): String? {
        val folders = summary.unreachableFolders
        val parts = buildList {
            if (folders.size == 1) {
                add("Couldn't open the ROM folder “${folderName(folders[0])}”. In Folders, remove it and add it again")
            }
            if (folders.size > 1) {
                val names = folders.joinToString(", ") { "“${folderName(it)}”" }
                add("Couldn't open the ROM folders $names. In Folders, remove them and add them again")
            }
            if (summary.failed == 1) add("1 file couldn't be read")
            if (summary.failed > 1) add("${summary.failed} files couldn't be read")
        }
        return parts.joinToString(". ").ifEmpty { null }
    }

    /** Label/value rows for the Game info dialog. */
    fun info(game: GameEntity): List<Pair<String, String>> = listOf(
        "Header title" to game.headerTitle.ifEmpty { "—" },
        "Region" to "${game.country} (${game.video})",
        "Map mode" to game.mapMode,
        "Chip" to (game.chip ?: "None"),
        "Save RAM" to saveRam(game),
        "CRC32" to String.format(Locale.ROOT, "%08X", game.crc32),
        "File" to game.fileName,
        "Size" to "${game.sizeBytes / 1024} KiB"
    )

    private fun saveRam(game: GameEntity): String = when {
        game.sramBytes == 0 -> "None"
        game.battery -> "${game.sramBytes / 1024} KiB, battery"
        else -> "${game.sramBytes / 1024} KiB"
    }
}

/**
 * What a tap on a cartridge does. While the shelf is on a second screen ([selectsFirst]) a tap on another card selects
 * it (the shelf shows it) and a tap on the selected card, or on the card with controller focus (gamepad A arrives as a
 * click on it), plays; on one screen every tap plays.
 */
data class TapMode(val selectsFirst: Boolean = false, val selectedKey: String? = null) {
    fun plays(key: String, focused: Boolean): Boolean = !selectsFirst || focused || key == selectedKey
}
