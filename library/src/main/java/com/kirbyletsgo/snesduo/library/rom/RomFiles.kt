package com.kirbyletsgo.snesduo.library.rom

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream

/** ROM file names, `.zip` handling and copier headers. Pure JVM. */
object RomFiles {
    /** Larger than any SNES cartridge (the biggest are 6 MiB; hacks reach 8 MiB). */
    const val MAX_ROM_BYTES = 16 * 1024 * 1024

    private const val COPIER_HEADER = 512
    private const val COPIER_MASK = 0x7FFFL
    private const val ZIP = "zip"
    private val ROM_EXTENSIONS = setOf("sfc", "smc")

    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    fun isRomName(name: String): Boolean = extension(name) in ROM_EXTENSIONS

    /** Files the library looks at: `.sfc`, `.smc` and `.zip`. */
    fun isScannable(name: String): Boolean = isRomName(name) || extension(name) == ZIP

    /** A zip entry that is a ROM; macOS resource forks (`__MACOSX/`, AppleDouble `._name`) are not. */
    fun isRomEntry(name: String): Boolean = !name.endsWith("/") &&
        !name.startsWith("__MACOSX/") &&
        !name.substringAfterLast('/').startsWith("._") &&
        isRomName(name)

    /**
     * A copier header is 512 extra bytes in front of the ROM. This is bsnes's own rule (`size & 0x7fff == 512`,
     * target-libretro/program.cpp), so the CRC we compute is of exactly the bytes the core loads.
     */
    fun hasCopierHeader(size: Long): Boolean = (size and COPIER_MASK) == COPIER_HEADER.toLong()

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
            // ISO-8859-1 never fails to decode, so zips whose names are Shift-JIS (no UTF-8 flag) still open.
            return ZipInputStream(input, Charsets.ISO_8859_1).use { zip ->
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

    private fun readBounded(stream: InputStream): ByteArray = ByteArrayOutputStream()
        .also { copyBounded(stream, it) }
        .toByteArray()

    /** Copies [stream] to [out], refusing more than [MAX_ROM_BYTES]. Returns the byte count. */
    fun copyBounded(stream: InputStream, out: OutputStream): Long {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            require(total <= MAX_ROM_BYTES) { "Too large to be a SNES ROM" }
            out.write(buf, 0, n)
        }
        return total
    }
}
