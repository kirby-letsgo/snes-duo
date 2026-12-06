package com.kirbyletsgo.snesduo.library.rom

/** What [TestRoms.withHeader] writes into a header. Defaults: a LoROM game with 8 KiB battery SRAM, USA. */
data class HeaderSpec(
    val title: String = "TEST GAME",
    val mapMode: Int = 0x20,
    val cartType: Int = 0x02,
    val ramCode: Int = 0x03,
    val destination: Int = 0x01,
    val maker: Int = 0x01,
    val expansionRamCode: Int = 0x00,
    val firstOpcode: Int = 0x78,
    val validChecksum: Boolean = true
)

/** Synthetic cartridges for header tests: no commercial ROM data, ever. */
object TestRoms {
    /** [size] bytes of NOP (0xEA), which scores as "no header" everywhere. */
    fun blank(size: Int): ByteArray = ByteArray(size) { 0xEA.toByte() }

    /**
     * Writes a header whose title starts at [headerOffset] (0x7FC0, 0xFFC0, 0x407FC0 or 0x40FFC0). The reset
     * vector points at $8000, whose byte in that bank half becomes [HeaderSpec.firstOpcode].
     */
    fun withHeader(rom: ByteArray, headerOffset: Int, spec: HeaderSpec = HeaderSpec()): ByteArray {
        val base = headerOffset - 0x10
        spec.title.padEnd(21).take(21).forEachIndexed { i, c -> rom[headerOffset + i] = c.code.toByte() }
        rom[base + 0x0D] = spec.expansionRamCode.toByte()
        rom[base + 0x25] = spec.mapMode.toByte()
        rom[base + 0x26] = spec.cartType.toByte()
        rom[base + 0x27] = 0x0C
        rom[base + 0x28] = spec.ramCode.toByte()
        rom[base + 0x29] = spec.destination.toByte()
        rom[base + 0x2A] = spec.maker.toByte()
        val checksum = 0x1234
        put16(rom, base + 0x2C, if (spec.validChecksum) 0xFFFF - checksum else 0)
        put16(rom, base + 0x2E, checksum)
        put16(rom, base + 0x4C, 0x8000)
        rom[base and 0x7FFF.inv()] = spec.firstOpcode.toByte()
        return rom
    }

    fun loRom(size: Int = 0x8000, spec: HeaderSpec = HeaderSpec()): ByteArray = withHeader(blank(size), 0x7FC0, spec)

    private fun put16(rom: ByteArray, at: Int, value: Int) {
        rom[at] = (value and 0xFF).toByte()
        rom[at + 1] = (value shr 8).toByte()
    }
}
