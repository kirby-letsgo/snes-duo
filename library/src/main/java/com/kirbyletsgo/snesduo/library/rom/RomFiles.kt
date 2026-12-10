package com.kirbyletsgo.snesduo.library.rom

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/** ROM file names, `.zip` handling and copier headers. Pure JVM. */
object RomFiles {
    /** Larger than any SNES cartridge (the biggest are 6 MiB; hacks reach 8 MiB). */
    const val MAX_ROM_BYTES = 16 * 1024 * 1024

    /**
     * What a zip may hold in front of its first ROM: entries skipped, and bytes those entries inflate to. Real ROM
     * zips carry a readme or two; past these limits (a zip bomb, an archive of everything) it isn't a ROM zip.
     */
    const val MAX_ZIP_ENTRIES = 256
    const val MAX_SKIPPED_ZIP_BYTES = 32L * 1024 * 1024

    private const val NO_ROM_IN_ZIP = "No .sfc or .smc file in that zip"
    private const val COPY_BUFFER = 64 * 1024
    private const val COPIER_HEADER = 512
    private const val LATIN1_MAX = 0xFF
    private const val COPIER_MASK = 0x7FFFL
    private const val ZIP = "zip"
    private const val MACOS_FORKS = "__MACOSX"
    private val ROM_EXTENSIONS = setOf("sfc", "smc")

    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()

    fun isRomName(name: String): Boolean = extension(name) in ROM_EXTENSIONS

    /** Files the library looks at: `.sfc`, `.smc` and `.zip`. */
    fun isScannable(name: String): Boolean = isRomName(name) || extension(name) == ZIP

    /**
     * A zip entry that is a ROM; folders and macOS resource forks (`__MACOSX/`, AppleDouble `._name`) are not. Paths
     * split on `/` or `\`, as [entryFileName] does, so zips written with Windows separators are judged the same.
     */
    fun isRomEntry(name: String): Boolean {
        val parts = name.split('/', '\\')
        return parts.last().isNotEmpty() &&
            parts.none { it == MACOS_FORKS } &&
            !parts.last().startsWith("._") &&
            isRomName(parts.last())
    }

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
     * Runs [block] on the ROM inside [input] with the ROM's own file name: the stream itself and [displayName] for
     * `.sfc`/`.smc`, or the first ROM entry of a `.zip` and that entry's name ([entryFileName]). Throws
     * [IllegalArgumentException] when [displayName] isn't a ROM or the zip holds none.
     */
    fun <T> withRomEntry(input: InputStream, displayName: String, block: (name: String, rom: InputStream) -> T): T {
        if (extension(displayName) == ZIP) {
            // ISO-8859-1 never fails to decode, so zips whose names are Shift-JIS (no UTF-8 flag) still open.
            return ZipInputStream(input, Charsets.ISO_8859_1).use { zip ->
                block(entryFileName(firstRomEntry(zip).name), zip)
            }
        }
        require(isRomName(displayName)) { "Not a SNES ROM: $displayName" }
        return block(displayName.substringAfterLast('/'), input)
    }

    /**
     * Moves [zip] to its first ROM entry. Skipped entries are drained here, counted, rather than by `nextEntry`
     * (which would inflate them unbounded); past [MAX_ZIP_ENTRIES] or [MAX_SKIPPED_ZIP_BYTES] the zip has no ROM.
     */
    private fun firstRomEntry(zip: ZipInputStream): ZipEntry {
        val buf = ByteArray(COPY_BUFFER)
        var skipped = 0L
        repeat(MAX_ZIP_ENTRIES) {
            val entry = zip.nextEntry ?: throw IllegalArgumentException(NO_ROM_IN_ZIP)
            if (isRomEntry(entry.name)) return entry
            while (true) {
                val n = zip.read(buf)
                if (n < 0) break
                skipped += n
                require(skipped <= MAX_SKIPPED_ZIP_BYTES) { NO_ROM_IN_ZIP }
            }
        }
        throw IllegalArgumentException(NO_ROM_IN_ZIP)
    }

    /** [withRomEntry] without the name. */
    fun <T> withRomStream(input: InputStream, displayName: String, block: (InputStream) -> T): T =
        withRomEntry(input, displayName) { _, rom -> block(rom) }

    /**
     * A zip entry's file name with its folders (`/` or `\`) dropped. A name stored without the zip's UTF-8 flag
     * arrives decoded as ISO-8859-1; it's re-read as UTF-8 when its bytes are valid UTF-8, else kept as it is.
     */
    fun entryFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
        if (base.any { it.code > LATIN1_MAX }) return base // the UTF-8 flag was set: already decoded
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(base.toByteArray(Charsets.ISO_8859_1))).toString()
        } catch (ignored: CharacterCodingException) {
            base
        }
    }

    /** The ROM (copier header included, if any) as bytes; at most [MAX_ROM_BYTES]. */
    fun read(input: InputStream, displayName: String): ByteArray = withRomStream(input, displayName) { readBounded(it) }

    private fun readBounded(stream: InputStream): ByteArray = ByteArrayOutputStream()
        .also { copyBounded(stream, it) }
        .toByteArray()

    /** Copies [stream] to [out], refusing more than [MAX_ROM_BYTES]. Returns the byte count. */
    fun copyBounded(stream: InputStream, out: OutputStream): Long {
        val buf = ByteArray(COPY_BUFFER)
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
