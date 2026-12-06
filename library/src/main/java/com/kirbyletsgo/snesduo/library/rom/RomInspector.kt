package com.kirbyletsgo.snesduo.library.rom

import java.util.zip.CRC32

/** What the library needs to know about a ROM image. [header] is null when it's too small to be a SNES ROM. */
data class RomInfo(val crc32: Long, val header: SnesHeader?)

object RomInspector {
    /** CRC32 and header of [rom], both with any copier header removed (as packs and RetroAchievements expect).
     * The copier-header rule is bsnes's, so this is the CRC of the bytes the core actually loads. */
    fun inspect(rom: ByteArray): RomInfo {
        val data = RomFiles.withoutCopierHeader(rom)
        val crc = CRC32().apply { update(data) }.value
        return RomInfo(crc, SnesHeaders.parse(data))
    }
}
