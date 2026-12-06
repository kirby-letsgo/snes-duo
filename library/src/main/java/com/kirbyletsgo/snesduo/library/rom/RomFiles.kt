package com.kirbyletsgo.snesduo.library.rom

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** ROM file names, `.zip` handling and copier headers. Pure JVM. */
object RomFiles {
    /** Larger than any SNES cartridge (the biggest are 6 MiB; hacks reach 8 MiB). */
    const val MAX_ROM_BYTES = 16 * 1024 * 1024

    private const val COPIER_HEADER = 512
    private const val ZIP = "zip"
    private val ROM_EXTENSIONS = setOf("sfc", "smc")

    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    fun isRomName(name: String): Boolean = extension(name) in ROM_EXTENSIONS

    /** Files the library looks at: `.sfc`, `.smc` and `.zip`. */
    fun isScannable(name: String): Boolean = isRomName(name) || extension(name) == ZIP

    fun isRomEntry(name: String): Boolean = !name.endsWith("/") && !name.startsWith("__MACOSX/") && isRomName(name)

    /** A copier header is 512 extra bytes in front of a ROM whose size is otherwise a multiple of 1 KiB. */
    fun hasCopierHeader(size: Long): Boolean = size % 1024 == COPIER_HEADER.toLong()

    fun withoutCopierHeader(rom: ByteArray): ByteArray =
        if (hasCopierHeader(rom.size.toLong())) rom.copyOfRange(COPIER_HEADER, rom.size) else rom

    /** "Chrono Trigger (USA).sfc" → "Chrono Trigger (USA)". */
    fun titleFromFileName(name: String): String {
        val base = name.substringAfterLast('/')
        return base.substringBeforeLast('.').trim().ifEmpty { base }
    }

    /**
     * Runs [block] on the ROM inside [input]: the stream itself for `.sfc`/`.smc`, or the first ROM entry of a
     * `.zip`. Throws [IllegalArgumentException] when [displayName] isn't a ROM or the zip holds none.
     */
    fun <T> withRomStream(input: InputStream, displayName: String, block: (InputStream) -> T): T {
        if (extension(displayName) == ZIP) {
            return ZipInputStream(input).use { zip ->
                generateSequence { zip.nextEntry }.firstOrNull { isRomEntry(it.name) }
                    ?: throw IllegalArgumentException("No .sfc or .smc file in that zip")
                block(zip)
            }
        }
        require(isRomName(displayName)) { "Not a SNES ROM: $displayName" }
        return block(input)
    }

    /** The ROM (copier header included, if any) as bytes; at most [MAX_ROM_BYTES]. */
    fun read(input: InputStream, displayName: String): ByteArray = withRomStream(input, displayName) { readBounded(it) }

    private fun readBounded(stream: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            require(out.size() + n <= MAX_ROM_BYTES) { "Too large to be a SNES ROM" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
