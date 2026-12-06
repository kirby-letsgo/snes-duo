package com.kirbyletsgo.snesduo.library.rom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnesHeaderTest {
    @Test fun `reads a LoROM header`() {
        val h = SnesHeaders.parse(TestRoms.loRom(spec = HeaderSpec(title = "SUPER TEST")))!!
        assertEquals("SUPER TEST", h.title)
        assertEquals(MapMode.LOROM, h.mapMode)
        assertEquals(0x7FC0, h.headerOffset)
        assertEquals("USA", h.country)
        assertEquals(VideoRegion.NTSC, h.video)
        assertEquals(8 * 1024, h.sramBytes)
        assertTrue(h.battery)
        assertTrue(h.checksumValid)
        assertTrue(h.confident)
        assertNull(h.chip)
    }

    @Test fun `finds a HiROM header`() {
        val rom = TestRoms.withHeader(TestRoms.blank(0x10000), 0xFFC0, HeaderSpec(mapMode = 0x21))
        val h = SnesHeaders.parse(rom)!!
        assertEquals(MapMode.HIROM, h.mapMode)
        assertEquals(0xFFC0, h.headerOffset)
    }

    @Test fun `finds an ExHiROM header`() {
        val rom = TestRoms.withHeader(TestRoms.blank(0x410000), 0x40FFC0, HeaderSpec(mapMode = 0x25))
        val h = SnesHeaders.parse(rom)!!
        assertEquals(MapMode.EXHIROM, h.mapMode)
        assertEquals(0x40FFC0, h.headerOffset)
    }

    @Test fun `better scoring location wins`() {
        val rom = TestRoms.blank(0x10000)
        TestRoms.withHeader(rom, 0x7FC0, HeaderSpec(title = "LO", validChecksum = false))
        TestRoms.withHeader(rom, 0xFFC0, HeaderSpec(title = "HI", mapMode = 0x21))
        assertEquals("HI", SnesHeaders.parse(rom)!!.title)
    }

    @Test fun `a tie goes to LoROM`() {
        val rom = TestRoms.blank(0x10000)
        TestRoms.withHeader(rom, 0x7FC0, HeaderSpec(title = "LO"))
        TestRoms.withHeader(rom, 0xFFC0, HeaderSpec(title = "HI", mapMode = 0x21))
        assertEquals("LO", SnesHeaders.parse(rom)!!.title)
    }

    @Test fun `implausible first opcode loses to a plausible one`() {
        val rom = TestRoms.blank(0x10000)
        TestRoms.withHeader(rom, 0x7FC0, HeaderSpec(title = "LO", firstOpcode = 0x00))
        TestRoms.withHeader(rom, 0xFFC0, HeaderSpec(title = "HI", mapMode = 0x21, validChecksum = false))
        assertEquals("HI", SnesHeaders.parse(rom)!!.title)
    }

    @Test fun `SA-1 cartridge`() {
        val h = SnesHeaders.parse(TestRoms.loRom(spec = HeaderSpec(mapMode = 0x23, cartType = 0x35)))!!
        assertEquals(MapMode.SA1, h.mapMode)
        assertEquals("SA-1", h.chip)
        assertTrue(h.battery)
        assertEquals(8 * 1024, h.sramBytes)
    }

    @Test fun `Super FX save RAM comes from the extended header`() {
        val spec = HeaderSpec(cartType = 0x15, ramCode = 0, maker = 0x33, expansionRamCode = 0x05)
        val h = SnesHeaders.parse(TestRoms.loRom(spec = spec))!!
        assertEquals("Super FX", h.chip)
        assertEquals(32 * 1024, h.sramBytes)
        assertTrue(h.battery)
    }

    @Test fun `Super FX without an extended header still has 32 KiB`() {
        val h = SnesHeaders.parse(TestRoms.loRom(spec = HeaderSpec(cartType = 0x13, ramCode = 0)))!!
        assertEquals(32 * 1024, h.sramBytes)
        assertFalse(h.battery)
    }

    @Test fun `PAL region`() {
        val h = SnesHeaders.parse(TestRoms.loRom(spec = HeaderSpec(destination = 0x02)))!!
        assertEquals("EUR", h.country)
        assertEquals(VideoRegion.PAL, h.video)
    }

    @Test fun `no battery and no SRAM`() {
        val h = SnesHeaders.parse(TestRoms.loRom(spec = HeaderSpec(cartType = 0x00, ramCode = 0)))!!
        assertEquals(0, h.sramBytes)
        assertFalse(h.battery)
    }

    @Test fun `title skips padding, trims, and maps half-width katakana`() {
        val rom = TestRoms.loRom(spec = HeaderSpec(title = ""))
        rom[0x7FC0] = 0xB1.toByte() // ｱ
        rom[0x7FC1] = 0xB2.toByte() // ｲ
        rom[0x7FC2] = 0x00
        rom[0x7FC3] = 'X'.code.toByte()
        rom[0x7FC4] = 0xFF.toByte()
        assertEquals("ｱｲX", SnesHeaders.parse(rom)!!.title)
    }

    @Test fun `invalid checksum is reported`() {
        assertFalse(SnesHeaders.parse(TestRoms.loRom(spec = HeaderSpec(validChecksum = false)))!!.checksumValid)
    }

    @Test fun `garbage still yields a best guess, marked not confident`() {
        val h = SnesHeaders.parse(ByteArray(0x8000))!!
        assertEquals(MapMode.LOROM, h.mapMode)
        assertFalse(h.confident)
        assertEquals("", h.title)
    }

    @Test fun `too small is not a ROM`() {
        assertNull(SnesHeaders.parse(ByteArray(0x7FFF)))
    }
}
