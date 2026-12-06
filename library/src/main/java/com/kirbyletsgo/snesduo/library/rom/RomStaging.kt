package com.kirbyletsgo.snesduo.library.rom

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

/** A ROM copied to where bsnes can open it, with its headerless CRC32. */
data class StagedRom(val romFile: File, val crc32: Long)

/**
 * Copies a ROM (`.sfc`, `.smc`, or the first of those inside a `.zip`) to `<stagingDir>/game.sfc`. bsnes names the
 * battery save after the ROM file, so every game's save is `game.srm` inside its own save folder.
 */
object RomStaging {
    private const val COPIER_HEADER = 512L

    fun stage(input: InputStream, displayName: String, stagingDir: File): StagedRom {
        stagingDir.mkdirs()
        val rom = File(stagingDir, "game.sfc")
        val tmp = File.createTempFile("game", ".tmp", stagingDir)
        try {
            val size = RomFiles.withRomStream(input, displayName) { src ->
                tmp.outputStream().use { RomFiles.copyBounded(src, it) }
            }
            val romBytes = if (RomFiles.hasCopierHeader(size)) size - COPIER_HEADER else size
            require(romBytes >= SnesHeaders.MIN_ROM_BYTES) { "Too small to be a SNES ROM" }
            Files.move(tmp.toPath(), rom.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        return StagedRom(rom, crc32Headerless(rom))
    }

    /** CRC32 of the ROM file without a 512-byte copier header. */
    fun crc32Headerless(file: File): Long {
        val crc = CRC32()
        file.inputStream().use { stream ->
            var toSkip = if (RomFiles.hasCopierHeader(file.length())) COPIER_HEADER else 0L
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
