package com.kirbyletsgo.snesduo.library.rom

import java.text.Normalizer

/** How the cartridge maps its ROM: from the header's map-mode byte, or from where the header was found. */
enum class MapMode { LOROM, HIROM, EXLOROM, EXHIROM, SA1, SDD1, SPC7110 }

/** The TV system a game was made for. */
enum class VideoRegion { NTSC, PAL }

/**
 * A SNES cartridge's internal header.
 *
 * @property headerOffset where the header's title starts in the ROM (copier header removed): 0x7FC0, 0xFFC0,
 *   0x407FC0 or 0x40FFC0.
 * @property country destination code as a short name ("USA", "JPN", "EUR", …) or "Unknown".
 * @property chip the coprocessor ("SA-1", "Super FX", "DSP", …), null for none.
 * @property sramBytes save RAM size plus expansion RAM (extended header, or Super FX's 32 KiB), like bsnes.
 * @property complementValid the header's checksum and its complement add up to 0xFFFF (the checksum itself isn't
 *   computed over the ROM).
 * @property confident false when no location looked like a real header (the best guess is still returned).
 */
data class SnesHeader(
    val title: String,
    val mapMode: MapMode,
    val headerOffset: Int,
    val country: String,
    val video: VideoRegion,
    val chip: String?,
    val sramBytes: Int,
    val battery: Boolean,
    val complementValid: Boolean,
    val confident: Boolean
)

/**
 * Finds and reads the internal header the way bsnes does (`heuristics/super-famicom.cpp`, GPL v3), so the library
 * agrees with the core: each candidate location is scored by the first opcode at its reset vector, the
 * checksum/complement pair and the map-mode byte; the best wins, ties going to LoROM, then HiROM, then ExLoROM.
 */
object SnesHeaders {
    /** Smallest image bsnes accepts. */
    const val MIN_ROM_BYTES = 0x8000

    // bsnes's scoring bases; the title is at base + 0x10.
    private const val LOROM = 0x7FB0
    private const val HIROM = 0xFFB0
    private const val EXLOROM = 0x407FB0
    private const val EXHIROM = 0x40FFB0
    private const val TITLE_LENGTH = 21
    private const val HALF_WIDTH_KATAKANA_OFFSET = 0xFEC0
    private const val SUPER_FX_RAM = 0x8000

    private val MOST_LIKELY = setOf(0x78, 0x18, 0x38, 0x9C, 0x4C, 0x5C)
    private val PLAUSIBLE = setOf(0xC2, 0xE2, 0xAD, 0xAE, 0xAC, 0xAF, 0xA9, 0xA2, 0xA0, 0x20, 0x22)
    private val IMPLAUSIBLE = setOf(0x40, 0x60, 0x6B, 0xCD, 0xEC, 0xCC)
    private val LEAST_LIKELY = setOf(0x00, 0x02, 0xDB, 0x42, 0xFF)

    private val MAP_MODES = mapOf(
        0x20 to MapMode.LOROM, 0x30 to MapMode.LOROM,
        0x21 to MapMode.HIROM, 0x31 to MapMode.HIROM,
        0x22 to MapMode.SDD1, 0x32 to MapMode.SDD1,
        0x23 to MapMode.SA1, 0x33 to MapMode.SA1,
        0x25 to MapMode.EXHIROM, 0x35 to MapMode.EXHIROM,
        0x2A to MapMode.SPC7110, 0x3A to MapMode.SPC7110
    )
    private val MODE_BY_LOCATION = mapOf(
        LOROM to MapMode.LOROM,
        HIROM to MapMode.HIROM,
        EXLOROM to MapMode.EXLOROM,
        EXHIROM to MapMode.EXHIROM
    )
    private val CHIPS = mapOf(
        0x0 to "DSP",
        0x1 to "Super FX",
        0x2 to "OBC1",
        0x3 to "SA-1",
        0x4 to "S-DD1",
        0x5 to "S-RTC",
        0xE to "Super Game Boy"
    )
    private val CUSTOM_CHIPS = mapOf(0x00 to "SPC7110", 0x01 to "ST010/ST011", 0x02 to "ST018", 0x10 to "Cx4")
    private val COUNTRIES = mapOf(
        0x00 to "JPN", 0x01 to "USA", 0x02 to "EUR", 0x03 to "SCN", 0x06 to "FRA", 0x07 to "HOL",
        0x08 to "ESP", 0x09 to "NOE", 0x0A to "ITA", 0x0B to "ROC", 0x0D to "KOR", 0x0F to "CAN",
        0x10 to "BRA", 0x11 to "AUS", 0x12 to "SCN"
    )
    private val NTSC_DESTINATIONS = setOf(0x00, 0x01, 0x0B, 0x0D, 0x0F, 0x10)
    private val BATTERY_TYPES = setOf(0x2, 0x5, 0x6)

    /** The header of [rom] (copier header already removed), or null when it's too small to be a SNES ROM. */
    fun parse(rom: ByteArray): SnesHeader? {
        if (rom.size < MIN_ROM_BYTES) return null
        val lo = score(rom, LOROM)
        val hi = score(rom, HIROM)
        val exLo = score(rom, EXLOROM).let { if (it > 0) it + 4 else 0 }
        val exHi = score(rom, EXHIROM).let { if (it > 0) it + 4 else 0 }
        val base = when {
            lo >= hi && lo >= exLo && lo >= exHi -> LOROM
            hi >= exLo && hi >= exHi -> HIROM
            exLo >= exHi -> EXLOROM
            else -> EXHIROM
        }
        // A non-LoROM base only wins with a positive score, which needs base + 0x50 bytes; LoROM always fits.
        return read(rom, base, confident = maxOf(lo, hi, exLo, exHi) > 0)
    }

    private fun read(rom: ByteArray, base: Int, confident: Boolean): SnesHeader {
        val cartType = u8(rom, base + 0x26)
        val destination = u8(rom, base + 0x29)
        return SnesHeader(
            title = title(rom, base + 0x10),
            mapMode = mapMode(u8(rom, base + 0x25), base),
            headerOffset = base + 0x10,
            country = COUNTRIES[destination] ?: "Unknown",
            video = if (destination in NTSC_DESTINATIONS) VideoRegion.NTSC else VideoRegion.PAL,
            chip = chip(cartType, u8(rom, base + 0x0F)),
            sramBytes = sramBytes(rom, base, cartType),
            battery = (cartType and 0x0F) in BATTERY_TYPES,
            complementValid = u16(rom, base + 0x2C) + u16(rom, base + 0x2E) == 0xFFFF,
            confident = confident
        )
    }

    private fun score(rom: ByteArray, base: Int): Int {
        if (rom.size < base + 0x50) return 0
        val reset = u16(rom, base + 0x4C)
        if (reset < 0x8000) return 0 // $00:0000-7FFF is never ROM
        val opcode = u8(rom, (base and 0x7FFF.inv()) or (reset and 0x7FFF))
        var score = when (opcode) {
            in MOST_LIKELY -> 8
            in PLAUSIBLE -> 4
            in IMPLAUSIBLE -> -4
            in LEAST_LIKELY -> -8
            else -> 0
        }
        if (u16(rom, base + 0x2C) + u16(rom, base + 0x2E) == 0xFFFF) score += 4
        val mapMode = u8(rom, base + 0x25) and 0x10.inv() // ignore the FastROM bit
        if (base == LOROM && mapMode == 0x20) score += 2
        if (base == HIROM && mapMode == 0x21) score += 2
        return maxOf(0, score)
    }

    private fun mapMode(mapByte: Int, base: Int): MapMode {
        val mode = MAP_MODES[mapByte] ?: MODE_BY_LOCATION.getValue(base)
        return if (mode == MapMode.LOROM && base == EXLOROM) MapMode.EXLOROM else mode
    }

    private fun chip(cartType: Int, subType: Int): String? {
        val low = cartType and 0x0F
        if (low < 0x3) return null
        val family = cartType shr 4
        return when (family) {
            // bsnes: SPC7110 needs low nibble 5 or 9 with subtype 0; the other custom chips are keyed by subtype.
            0xF -> CUSTOM_CHIPS[subType]?.takeIf { subType != 0x00 || low == 0x5 || low == 0x9 }
            0xE -> if (low == 0x3) CHIPS[family] else null
            else -> CHIPS[family]
        }
    }

    /** bsnes's `ramSize() + expansionRamSize()`. */
    private fun sramBytes(rom: ByteArray, base: Int, cartType: Int): Int = sizeFromCode(u8(rom, base + 0x28)) +
        expansionRamBytes(rom, base, cartType)

    private fun expansionRamBytes(rom: ByteArray, base: Int, cartType: Int): Int {
        if (u8(rom, base + 0x2A) == 0x33) {
            val expansion = sizeFromCode(u8(rom, base + 0x0D))
            if (expansion > 0) return expansion
        }
        // Super FX: Star Fox / Starwing lack an extended header but still have expansion RAM.
        return if (cartType shr 4 == 0x1) SUPER_FX_RAM else 0
    }

    private fun sizeFromCode(code: Int): Int {
        val c = minOf(code and 0x0F, 8)
        return if (c > 0) 1024 shl c else 0
    }

    /** NFKC turns the half-width katakana bytes into the ordinary katakana bsnes shows (and matches titles by). */
    private fun title(rom: ByteArray, offset: Int): String =
        Normalizer.normalize(rawTitle(rom, offset), Normalizer.Form.NFKC)
            .trim()

    private fun rawTitle(rom: ByteArray, offset: Int): String = buildString {
        for (i in 0 until TITLE_LENGTH) {
            val b = u8(rom, offset + i)
            when (b) {
                in 0x20..0x7E -> append(b.toChar())
                in 0xA1..0xDF -> append((b + HALF_WIDTH_KATAKANA_OFFSET).toChar())
                else -> Unit // 0x00 / 0xFF padding, 0x80-0xA0 and anything unprintable
            }
        }
    }

    private fun u8(rom: ByteArray, i: Int): Int = rom[i].toInt() and 0xFF

    private fun u16(rom: ByteArray, i: Int): Int = u8(rom, i) or (u8(rom, i + 1) shl 8)
}
