package com.kirbyletsgo.snesduo.library.rom

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RomStagingTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun romBytes(size: Int = 0x8000) = ByteArray(size) { (it * 7).toByte() }

    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value

    private fun hex(crc: Long) = String.format(Locale.ROOT, "%08X", crc)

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

    @Test fun `stages a plain sfc as game sfc in a folder named after its crc`() {
        val rom = romBytes()
        val dir = tmp.newFolder("staging")
        val staged = RomStaging.stage(ByteArrayInputStream(rom), "Chrono Trigger (USA).sfc", dir)
        assertArrayEquals(rom, staged.romFile.readBytes())
        assertEquals(File(dir, "${hex(crc(rom))}/game.sfc"), staged.romFile)
        assertEquals(crc(rom), staged.crc32)
    }

    @Test fun `two games get separate staged files`() {
        val dir = tmp.newFolder("staging")
        val a = romBytes()
        val b = ByteArray(0x8000) { (it * 11 + 1).toByte() }
        val stagedA = RomStaging.stage(ByteArrayInputStream(a), "A.sfc", dir)
        val stagedB = RomStaging.stage(ByteArrayInputStream(b), "B.sfc", dir)
        assertArrayEquals(a, stagedA.romFile.readBytes())
        assertArrayEquals(b, stagedB.romFile.readBytes())
    }

    @Test fun `a copier header doesn't change the staged folder`() {
        val rom = romBytes()
        val staged = RomStaging.stage(ByteArrayInputStream(ByteArray(512) + rom), "H.smc", tmp.newFolder("staging"))
        assertEquals(hex(crc(rom)), staged.romFile.parentFile!!.name)
        assertEquals(crc(rom), staged.crc32)
    }

    @Test fun `extracts the first rom from a zip`() {
        val rom = romBytes()
        val zip = zipOf("readme.txt" to "hi".toByteArray(), "__MACOSX/Game.smc" to ByteArray(4), "Game.smc" to rom)
        val staged = RomStaging.stage(ByteArrayInputStream(zip), "Game.zip", tmp.newFolder("staging"))
        assertArrayEquals(rom, staged.romFile.readBytes())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `zip without a rom is rejected`() {
        val zip = zipOf("readme.txt" to "hi".toByteArray())
        RomStaging.stage(ByteArrayInputStream(zip), "Nothing.zip", tmp.newFolder("staging"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non rom file is rejected`() {
        RomStaging.stage(ByteArrayInputStream(ByteArray(10)), "notes.txt", tmp.newFolder("staging"))
    }

    @Test fun `crc skips a 512 byte copier header`() {
        val rom = romBytes()
        val file = File(tmp.root, "h.smc").apply { writeBytes(ByteArray(512) + rom) }
        assertEquals(crc(rom), RomStaging.crc32Headerless(file))
    }

    @Test fun `failed staging leaves the previous rom intact and no tmp file`() {
        val staging = tmp.newFolder("staging")
        val rom = romBytes()
        RomStaging.stage(ByteArrayInputStream(rom), "Good.sfc", staging)
        try {
            RomStaging.stage(ByteArrayInputStream(zipOf("readme.txt" to "hi".toByteArray())), "Bad.zip", staging)
            fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
        assertArrayEquals(rom, File(staging, "${hex(crc(rom))}/game.sfc").readBytes())
        assertEquals(listOf(hex(crc(rom))), staging.list()!!.toList())
        assertTrue(staging.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test fun `a zip bigger than the rom limit is refused and leaves no staged rom`() {
        val dir = tmp.newFolder("staging")
        val zip = zipOf("Big.sfc" to ByteArray(RomFiles.MAX_ROM_BYTES + 1))
        try {
            RomStaging.stage(ByteArrayInputStream(zip), "Big.zip", dir)
            fail("expected a rejection")
        } catch (expected: IllegalArgumentException) {
            assertTrue(dir.list()!!.isEmpty())
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `too small a rom is refused like the library does`() {
        RomStaging.stage(ByteArrayInputStream(ByteArray(1024)), "Tiny.sfc", tmp.newFolder("staging"))
    }

    @Test fun `AppleDouble entries are skipped`() {
        val rom = romBytes()
        val zip = zipOf("._Game.sfc" to ByteArray(4), "Game.sfc" to rom)
        val staged = RomStaging.stage(ByteArrayInputStream(zip), "Game.zip", tmp.newFolder("staging"))
        assertArrayEquals(rom, staged.romFile.readBytes())
    }
}
