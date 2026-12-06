package com.kirbyletsgo.snesduo.library.rom

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
