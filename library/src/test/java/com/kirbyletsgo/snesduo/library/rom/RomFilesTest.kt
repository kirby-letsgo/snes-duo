package com.kirbyletsgo.snesduo.library.rom

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RomFilesTest {
    private val rom = ByteArray(0x8000) { (it * 7).toByte() }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test fun `reads a plain rom`() {
        assertArrayEquals(rom, RomFiles.read(ByteArrayInputStream(rom), "Game.SFC"))
    }

    @Test fun `reads the first rom entry of a zip, skipping macOS metadata`() {
        val zip = zipOf("readme.txt" to "hi".toByteArray(), "__MACOSX/Game.smc" to ByteArray(4), "Game.smc" to rom)
        assertArrayEquals(rom, RomFiles.read(ByteArrayInputStream(zip), "Game.zip"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `zip without a rom is rejected`() {
        RomFiles.read(ByteArrayInputStream(zipOf("readme.txt" to ByteArray(1))), "Nothing.zip")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `other files are rejected`() {
        RomFiles.read(ByteArrayInputStream(rom), "notes.txt")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `oversized files are rejected`() {
        val huge = object : InputStream() {
            var left = RomFiles.MAX_ROM_BYTES + 1L
            override fun read(): Int = if (left-- > 0) 0 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) return -1
                val n = minOf(len.toLong(), left).toInt()
                left -= n
                return n
            }
        }
        RomFiles.read(huge, "big.sfc")
    }

    @Test fun `copier header detection and removal`() {
        assertTrue(RomFiles.hasCopierHeader(0x8000 + 512L))
        assertFalse(RomFiles.hasCopierHeader(0x8000L))
        // bsnes: size & 0x7fff == 512, which is not the same as size % 1024 == 512.
        assertTrue(RomFiles.hasCopierHeader(0x10000 + 512L))
        assertFalse(RomFiles.hasCopierHeader(0x8000 + 1536L))
        val headered = ByteArray(512) + rom
        assertArrayEquals(rom, RomFiles.withoutCopierHeader(headered))
        assertArrayEquals(rom, RomFiles.withoutCopierHeader(rom))
    }

    @Test fun `names`() {
        assertTrue(RomFiles.isRomEntry("Some Game.SFC"))
        assertTrue(RomFiles.isRomEntry("dir/game.smc"))
        assertFalse(RomFiles.isRomEntry("dir/"))
        assertFalse(RomFiles.isRomEntry("__MACOSX/game.sfc"))
        assertFalse(RomFiles.isRomEntry("game.gba"))
        assertTrue(RomFiles.isScannable("Game.ZIP"))
        assertTrue(RomFiles.isScannable("Game.sfc"))
        assertFalse(RomFiles.isScannable("Game.7z"))
        assertEquals("Chrono Trigger (USA)", RomFiles.titleFromFileName("Chrono Trigger (USA).sfc"))
        assertEquals("Game", RomFiles.titleFromFileName("dir/Game.zip"))
        assertEquals("noext", RomFiles.titleFromFileName("noext"))
    }

    @Test fun `zip entry names in Shift-JIS still open`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("AAAA.sfc"))
            zip.write(byteArrayOf(1, 2, 3))
            zip.closeEntry()
        }
        val bytes = out.toByteArray()
        // Replace the name's "AAAA" (local header and central directory) with Shift-JIS bytes.
        val sjis = byteArrayOf(0x83.toByte(), 0x58, 0x81.toByte(), 0x5B)
        for (i in 0 until bytes.size - 4) {
            val tag = String(bytes, i, 4, Charsets.ISO_8859_1)
            if (tag == "AAAA") sjis.copyInto(bytes, i)
            // Real Shift-JIS zips lack the UTF-8 name flag (bit 11 of the flags) that ZipOutputStream sets.
            if (tag == "PK\u0003\u0004") bytes[i + 7] = (bytes[i + 7].toInt() and 0x08.inv()).toByte()
            if (tag == "PK\u0001\u0002") bytes[i + 9] = (bytes[i + 9].toInt() and 0x08.inv()).toByte()
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), RomFiles.read(ByteArrayInputStream(bytes), "x.zip"))
    }

    @Test fun `macOS resource forks are not roms`() {
        assertFalse(RomFiles.isRomEntry("__MACOSX/Game.sfc"))
        assertFalse(RomFiles.isRomEntry("dir/._Game.sfc"))
        assertTrue(RomFiles.isRomEntry("dir/Game.sfc"))
    }

    @Test fun `junk is skipped with backslash separators too`() {
        assertFalse(RomFiles.isRomEntry("__MACOSX\\Game.sfc"))
        assertFalse(RomFiles.isRomEntry("roms\\__MACOSX\\Game.sfc"))
        assertFalse(RomFiles.isRomEntry("dir\\._Game.sfc"))
        assertFalse(RomFiles.isRomEntry("dir\\"))
        assertTrue(RomFiles.isRomEntry("dir\\Game.sfc"))
        val rom = TestRoms.loRom(0x8000)
        val zip = zipOf("__MACOSX\\Game.sfc" to ByteArray(4), "dir\\._Game.sfc" to ByteArray(4), "dir\\Game.sfc" to rom)
        RomFiles.withRomEntry(ByteArrayInputStream(zip), "g.zip") { name, stream ->
            assertEquals("Game.sfc", name)
            assertArrayEquals(rom, stream.readBytes())
        }
    }

    @Test fun `a zip inflating too much before its rom is not a rom zip`() {
        val bomb = ByteArray((RomFiles.MAX_SKIPPED_ZIP_BYTES + 1).toInt()) // zeros: deflates to almost nothing
        val zip = zipOf("filler.bin" to bomb, "Game.sfc" to rom)
        assertTrue(zip.size < 1024 * 1024)
        val error = assertThrows(IllegalArgumentException::class.java) {
            RomFiles.read(ByteArrayInputStream(zip), "Bomb.zip")
        }
        assertEquals("No .sfc or .smc file in that zip", error.message)
    }

    @Test fun `a zip with too many entries before its rom is not a rom zip`() {
        val junk = (0 until RomFiles.MAX_ZIP_ENTRIES).map { "junk$it.txt" to ByteArray(1) }
        val zip = zipOf(*junk.toTypedArray(), "Game.sfc" to rom)
        assertThrows(IllegalArgumentException::class.java) { RomFiles.read(ByteArrayInputStream(zip), "Many.zip") }
    }

    @Test fun `a rom behind small entries within the limits keeps its own name`() {
        val junk = (0 until RomFiles.MAX_ZIP_ENTRIES - 1).map { "junk$it.txt" to ByteArray(16) }
        val zip = zipOf(*junk.toTypedArray(), "dir/Game.sfc" to rom)
        RomFiles.withRomEntry(ByteArrayInputStream(zip), "Archive.zip") { name, stream ->
            assertEquals("Game.sfc", name)
            assertArrayEquals(rom, stream.readBytes())
        }
    }
}
