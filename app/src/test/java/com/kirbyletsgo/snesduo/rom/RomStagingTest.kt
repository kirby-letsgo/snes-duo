package com.kirbyletsgo.snesduo.rom

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RomStagingTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun romBytes(size: Int = 0x8000) = ByteArray(size) { (it * 7).toByte() }

    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value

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

    @Test fun `stages a plain sfc and names the save folder by title and crc`() {
        val rom = romBytes()
        val staged = RomStaging.stage(
            ByteArrayInputStream(rom),
            "Chrono Trigger (USA).sfc",
            tmp.newFolder("staging"),
            tmp.newFolder("saves")
        )
        assertArrayEquals(rom, staged.romFile.readBytes())
        assertEquals("game.sfc", staged.romFile.name)
        assertEquals(crc(rom), staged.crc32)
        assertEquals("Chrono Trigger (USA) [%08X]".format(crc(rom)), staged.saveDir.name)
        assertTrue(staged.saveDir.isDirectory)
    }

    @Test fun `extracts the first rom from a zip`() {
        val rom = romBytes()
        val zip = zipOf("readme.txt" to "hi".toByteArray(), "__MACOSX/Game.smc" to ByteArray(4), "Game.smc" to rom)
        val staged = RomStaging.stage(
            ByteArrayInputStream(zip),
            "Game.zip",
            tmp.newFolder("staging"),
            tmp.newFolder("saves")
        )
        assertArrayEquals(rom, staged.romFile.readBytes())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `zip without a rom is rejected`() {
        val zip = zipOf("readme.txt" to "hi".toByteArray())
        RomStaging.stage(
            ByteArrayInputStream(zip),
            "Nothing.zip",
            tmp.newFolder("staging"),
            tmp.newFolder("saves")
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non rom file is rejected`() {
        RomStaging.stage(
            ByteArrayInputStream(ByteArray(10)),
            "notes.txt",
            tmp.newFolder("staging"),
            tmp.newFolder("saves")
        )
    }

    @Test fun `crc skips a 512 byte copier header`() {
        val rom = romBytes()
        val headered = ByteArray(512) + rom
        val file = File(tmp.root, "h.smc").apply { writeBytes(headered) }
        assertEquals(crc(rom), RomStaging.crc32Headerless(file))
    }

    @Test fun `rom entry filter`() {
        assertTrue(RomStaging.isRomEntry("Some Game.SFC"))
        assertTrue(RomStaging.isRomEntry("dir/game.smc"))
        assertFalse(RomStaging.isRomEntry("dir/"))
        assertFalse(RomStaging.isRomEntry("__MACOSX/game.sfc"))
        assertFalse(RomStaging.isRomEntry("game.gba"))
    }

    @Test fun `failed staging leaves the previous rom intact and no tmp file`() {
        val staging = tmp.newFolder("staging")
        val saves = tmp.newFolder("saves")
        val rom = romBytes()
        RomStaging.stage(ByteArrayInputStream(rom), "Good.sfc", staging, saves)
        val zip = zipOf("readme.txt" to "hi".toByteArray())
        try {
            RomStaging.stage(ByteArrayInputStream(zip), "Bad.zip", staging, saves)
            fail("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
        assertArrayEquals(rom, File(staging, "game.sfc").readBytes())
        assertEquals(listOf("game.sfc"), staging.list()!!.toList())
        assertTrue(staging.listFiles()!!.none { it.name.endsWith(".tmp") })
    }
}
