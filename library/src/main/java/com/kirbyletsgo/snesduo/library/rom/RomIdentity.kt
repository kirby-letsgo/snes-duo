package com.kirbyletsgo.snesduo.library.rom

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32

/** A ROM's names: its own ([romName], the entry's inside a zip) and the file's ([containerName], the zip's). */
data class RomNames(val romName: String, val containerName: String)

/**
 * What a ScreenScraper lookup sends about a ROM. For a `.zip` it describes the ROM inside, never the zip: [romName]
 * is the entry's file name. [romSize], [crc32] and [md5] are all of the ROM without its copier header (bsnes's rule),
 * as the library's CRC32 is. [containerName] is the file's own name: ScreenScraper is never sent it.
 */
data class RomIdentity(
    val crc32: Long,
    val md5: String,
    val romName: String,
    val romSize: Long,
    val containerName: String
) {
    val crcHex: String get() = "%08X".format(Locale.ROOT, crc32)
}

object RomIdentities {
    /** The names only, for the artwork folder: reads no further than a zip's first ROM entry header. Blocking. */
    fun names(input: InputStream, displayName: String): RomNames =
        RomFiles.withRomEntry(input, displayName) { name, _ -> RomNames(name, displayName.substringAfterLast('/')) }

    /** Reads the whole ROM (at most [RomFiles.MAX_ROM_BYTES]) and hashes it: only when ScreenScraper is asked. */
    fun read(input: InputStream, displayName: String): RomIdentity =
        RomFiles.withRomEntry(input, displayName) { name, rom ->
            val raw = ByteArrayOutputStream().also { RomFiles.copyBounded(rom, it) }.toByteArray()
            val data = RomFiles.withoutCopierHeader(raw)
            RomIdentity(
                crc32 = CRC32().apply { update(data) }.value,
                md5 = MessageDigest.getInstance("MD5").digest(data).joinToString("") { "%02x".format(it) },
                romName = name,
                romSize = data.size.toLong(),
                containerName = displayName.substringAfterLast('/')
            )
        }
}
