package com.kirbyletsgo.snesduo.saves

import java.io.File
import java.util.Locale

/**
 * Every game's saves live in `<savesRoot>/<title> [<CRC32>]/` (battery save `game.srm`, states in `states/`).
 * The folder is found by its `[CRC32]` suffix, so renaming the ROM file keeps its saves.
 */
object SaveFolders {
    private val UNSAFE_NAME_CHARS = Regex("[\\\\/:*?\"<>|]")
    private const val MAX_TITLE = 80

    fun forGame(savesRoot: File, title: String, crc32: Long): File {
        val suffix = String.format(Locale.ROOT, "[%08X]", crc32)
        savesRoot.listFiles()
            ?.firstOrNull { it.isDirectory && it.name.endsWith(suffix, ignoreCase = true) }
            ?.let { return it }
        val safe = title.replace(UNSAFE_NAME_CHARS, "_").trim().take(MAX_TITLE).ifEmpty { "Game" }
        return File(savesRoot, "$safe $suffix").apply { mkdirs() }
    }
}
