package com.kirbyletsgo.snesduo.rom

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

/** A ROM copied to where bsnes can open it, plus the folder its saves live in. */
data class StagedRom(val romFile: File, val saveDir: File, val crc32: Long)

/**
 * Copies a picked ROM (`.sfc`, `.smc`, or the first of those inside a `.zip`) to `<stagingDir>/game.sfc`.
 * bsnes names the battery save after the ROM file, so every game's save is `game.srm` inside its own
 * save folder `<title> [<CRC32>]`. Folders are identified by the `[CRC32]` suffix.
 */
object RomStaging {
    private val ROM_EXTENSIONS = setOf("sfc", "smc")
    private val UNSAFE_NAME_CHARS = Regex("[\\\\/:*?\"<>|]")
    private const val COPIER_HEADER = 512L

    fun isRomName(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in ROM_EXTENSIONS

    fun isRomEntry(name: String): Boolean = !name.endsWith("/") && !name.startsWith("__MACOSX/") && isRomName(name)

    fun stage(input: InputStream, displayName: String, stagingDir: File, savesRoot: File): StagedRom {
        stagingDir.mkdirs()
        val rom = File(stagingDir, "game.sfc")
        val tmp = File.createTempFile("game", ".tmp", stagingDir)
        try {
            if (displayName.lowercase().endsWith(".zip")) {
                extractRom(input, tmp)
            } else {
                require(isRomName(displayName)) { "Not a SNES ROM: $displayName" }
                tmp.outputStream().use { input.copyTo(it) }
            }
            Files.move(tmp.toPath(), rom.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        val crc = crc32Headerless(rom)
        val title = displayName.substringBeforeLast('.').replace(UNSAFE_NAME_CHARS, "_").take(80)
        val saveDir = File(savesRoot, "%s [%08X]".format(title, crc)).apply { mkdirs() }
        return StagedRom(rom, saveDir, crc)
    }

    private fun extractRom(input: InputStream, dest: File) {
        ZipInputStream(input).use { zip ->
            generateSequence { zip.nextEntry }.firstOrNull { isRomEntry(it.name) }
                ?: throw IllegalArgumentException("No .sfc or .smc file in that zip")
            dest.outputStream().use { zip.copyTo(it) }
        }
    }

    /** CRC32 of the ROM without a 512-byte copier header (present when size % 1024 == 512). */
    fun crc32Headerless(file: File): Long {
        val crc = CRC32()
        file.inputStream().use { stream ->
            var toSkip = if (file.length() % 1024 == COPIER_HEADER) COPIER_HEADER else 0L
            while (toSkip > 0) {
                val skipped = stream.skip(toSkip)
                require(skipped > 0) { "Unexpected end of ROM" }
                toSkip -= skipped
            }
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                crc.update(buf, 0, n)
            }
        }
        return crc.value
    }
}
