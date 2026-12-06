package com.kirbyletsgo.snesduo.companion

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The demo pack is for tests only: its manifest matches nothing but the synthetic LoROM cartridge that
 * `engine/src/test/native/rom_builder.c` (`sd_build_test_rom`) writes, so it can never run on a real game. The CRCs
 * are that 32 KiB image's CRC32 (it has no copier header): NTSC A8F458B5, PAL 7209CCEA. If rom_builder's test cart
 * changes, recompute them and update `src/test/fixtures/demo-pack/manifest.json`.
 */
class DemoPackTest {
    private val manifest = PackManifest.parse(File("src/test/fixtures/demo-pack/manifest.json").readText())

    @Test
    fun matchesOnlyTheSyntheticTestCartridge() {
        assertEquals(listOf(0xA8F458B5L, 0x7209CCEAL), manifest.crc32s)
        assertEquals(emptyList<String>(), manifest.titles)
        assertEquals(PackMatch.CRC, manifest.match(0xA8F458B5L, "SNESDUO TEST"))
        // A header title alone never offers it ("may work" is for title matches only).
        assertEquals(PackMatch.NONE, manifest.match(0x12345678L, "SNESDUO TEST"))
    }
}
