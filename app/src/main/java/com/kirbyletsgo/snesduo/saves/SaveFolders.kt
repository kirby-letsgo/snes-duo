package com.kirbyletsgo.snesduo.saves

import java.io.File
import java.util.Locale

/**
 * Every game's saves live in `<savesRoot>/<title> [<CRC32>]/` (battery save `game.srm`, its backup `game.srm.bak`,
 * states in `states/`). The folder is found by its `[CRC32]` suffix, so renaming the ROM file keeps its saves.
 */
object SaveFolders {
    private val UNSAFE_NAME_CHARS = Regex("[\\\\/:*?\"<>|]")
    private val CONTROL_CHARS = Regex("\\p{Cc}")
    private val SPACES = Regex("\\s+")
    private const val MAX_TITLE = 80

    /**
     * The game's folder, created when absent. If several folders end with the same `[CRC32]` (renamed by hand,
     * copied), the one named exactly like the current title wins, otherwise the first by name.
     */
    fun forGame(savesRoot: File, title: String, crc32: Long): File =
        find(savesRoot, title, crc32) ?: File(savesRoot, "${safeName(title)} ${suffix(crc32)}").apply { mkdirs() }

    /** The folder [forGame] would return, or null when the game has none yet. Creates nothing. */
    fun find(savesRoot: File, title: String, crc32: Long): File? {
        val suffix = suffix(crc32)
        val matches = savesRoot.listFiles { f -> f.isDirectory && f.name.endsWith(suffix, ignoreCase = true) }
            .orEmpty()
            .sortedBy { it.name }
        val exact = "${safeName(title)} $suffix"
        return matches.firstOrNull { it.name == exact } ?: matches.firstOrNull()
    }

    /** Where the game's save states live (`StateSlots`). */
    fun statesDir(saveDir: File): File = File(saveDir, "states")

    /** A library game's battery save: ROMs are staged as `game.sfc` (RomStaging), so bsnes writes `game.srm`. */
    fun libraryBatterySave(saveDir: File): File = batterySave(saveDir, File("game.sfc"))

    private fun suffix(crc32: Long): String = String.format(Locale.ROOT, "[%08X]", crc32)

    /**
     * The battery save bsnes reads and writes for [romFile] in [saveDir]: the ROM's file name with its extension
     * replaced by `.srm`, as bsnes's libretro target names it. ROMs are staged as `game.sfc`, so this is `game.srm`.
     */
    fun batterySave(saveDir: File, romFile: File): File = File(saveDir, "${romFile.nameWithoutExtension}.srm")

    /** A file-system-safe, at most [MAX_TITLE] chars long version of [title] (never splitting a surrogate pair). */
    internal fun safeName(title: String): String {
        val cleaned = title.replace(CONTROL_CHARS, "")
            .replace(UNSAFE_NAME_CHARS, "_")
            .replace(SPACES, " ")
            .trim()
        var end = minOf(cleaned.length, MAX_TITLE)
        if (end < cleaned.length && Character.isHighSurrogate(cleaned[end - 1])) end--
        return cleaned.substring(0, end).trim().ifEmpty { "Game" }
    }
}
