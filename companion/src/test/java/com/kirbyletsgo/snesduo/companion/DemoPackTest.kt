package com.kirbyletsgo.snesduo.companion

import java.io.File
import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The demo pack is for tests only: its manifest matches nothing but the synthetic LoROM cartridge that
 * `engine/src/test/native/rom_builder.c` (`sd_build_test_rom`) writes, so it can never run on a real game. This test
 * builds the same 32 KiB image (NTSC and PAL) and checks the manifest lists exactly their CRC32s. If rom_builder's
 * test cart changes, change [testCart] to match and update `src/test/fixtures/demo-pack/manifest.json`.
 */
class DemoPackTest {
    private val manifest = PackManifest.parse(File("src/test/fixtures/demo-pack/manifest.json").readText())

    /** A Kotlin copy of `sd_build_test_rom(path, pal)` and the `write_rom` it calls. */
    private fun testCart(pal: Boolean): ByteArray {
        val code = intArrayOf(
            0x78, // SEI
            0xA9, 0x42, // LDA #$42
            0x8F, 0x00, 0x00, 0x70, // STA $700000
            0xA9, 0x01, // LDA #$01
            0x8D, 0x00, 0x42, // STA $4200
            0xAD, 0x18, 0x42, // loop: LDA $4218
            0x85, 0x12, // STA $12
            0xAD, 0x19, 0x42, // LDA $4219
            0x85, 0x13, // STA $13
            0xE6, 0x10, // INC $10
            0x80, 0xF2 // BRA loop
        )
        val rom = ByteArray(ROM_SIZE) { 0xEA.toByte() } // NOP
        code.forEachIndexed { i, b -> rom[i] = b.toByte() }
        val title = "SNESDUO TEST".padEnd(TITLE_LENGTH)
        title.forEachIndexed { i, c -> rom[0x7FC0 + i] = c.code.toByte() }
        rom[0x7FD5] = 0x20 // LoROM, SlowROM
        rom[0x7FD6] = 0x02 // ROM + RAM + battery
        rom[0x7FD7] = 0x05 // 32 KiB ROM
        rom[0x7FD8] = 0x01 // 2 KiB SRAM
        rom[0x7FD9] = if (pal) 0x02 else 0x01
        rom[0x7FDA] = 0x00
        rom[0x7FDB] = 0x00
        rom[0x7FDC] = 0xFF.toByte() // complement placeholder
        rom[0x7FDD] = 0xFF.toByte()
        rom[0x7FDE] = 0x00 // checksum placeholder
        rom[0x7FDF] = 0x00
        rom[0x7FFC] = 0x00 // RESET vector -> $8000
        rom[0x7FFD] = 0x80.toByte()
        val sum = rom.sumOf { it.toInt() and 0xFF } and 0xFFFF
        val complement = sum.inv() and 0xFFFF
        rom[0x7FDC] = complement.toByte()
        rom[0x7FDD] = (complement shr 8).toByte()
        rom[0x7FDE] = sum.toByte()
        rom[0x7FDF] = (sum shr 8).toByte()
        return rom
    }

    private fun crc(bytes: ByteArray): Long = CRC32().apply { update(bytes) }.value

    @Test
    fun matchesOnlyTheSyntheticTestCartridge() {
        val ntsc = crc(testCart(pal = false))
        val pal = crc(testCart(pal = true))
        assertEquals(listOf(ntsc, pal), manifest.crc32s)
        assertEquals(emptyList<String>(), manifest.titles)
        assertEquals(PackMatch.CRC, manifest.match(ntsc, "SNESDUO TEST"))
        // A header title alone never offers it ("may work" is for title matches only).
        assertEquals(PackMatch.NONE, manifest.match(0x12345678L, "SNESDUO TEST"))
    }

    private companion object {
        const val ROM_SIZE = 0x8000
        const val TITLE_LENGTH = 21
    }
}
