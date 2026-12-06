package com.kirbyletsgo.snesduo.launch

import com.kirbyletsgo.snesduo.library.scan.RomDocument
import com.kirbyletsgo.snesduo.library.scan.RomSource
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameLauncherTest {
    @get:Rule val tmp = TemporaryFolder()

    private val rom = ByteArray(0x8000) { (it * 3).toByte() }
    private val crc = CRC32().apply { update(rom) }.value

    private val source = object : RomSource {
        override fun list(folderUri: String) = emptyList<RomDocument>()

        override fun open(fileUri: String): InputStream = when (fileUri) {
            "content://rom" -> ByteArrayInputStream(rom)
            "content://revoked" -> throw SecurityException("Permission Denial")
            else -> throw IOException("missing")
        }
    }

    private var runningCrc: Long? = null
    private val launcher by lazy {
        GameLauncher(source, File(tmp.root, "staged"), File(tmp.root, "saves")) { runningCrc }
    }
    private fun hex(crc: Long) = String.format(Locale.ROOT, "%08X", crc)

    @Test fun `stages the rom and makes its save folder`() {
        val target = launcher.prepare("content://rom", "Game (USA).sfc", "Game (USA)")
        assertArrayEquals(rom, target.romFile.readBytes())
        assertEquals(crc, target.crc32)
        assertEquals("Game (USA)", target.title)
        assertEquals(String.format(Locale.ROOT, "Game (USA) [%08X]", crc), target.saveDir.name)
    }

    @Test fun `reuses the save folder with the same crc`() {
        val old = File(tmp.root, String.format(Locale.ROOT, "saves/Old Name [%08X]", crc)).apply { mkdirs() }
        assertEquals(old, launcher.prepare("content://rom", "New.sfc", "New").saveDir)
    }

    @Test(expected = IOException::class)
    fun `a missing file fails`() {
        launcher.prepare("content://gone", "x.sfc", "x")
    }

    @Test fun `revoked folder access becomes a readable IOException`() {
        val e = assertThrows(IOException::class.java) { launcher.prepare("content://revoked", "x.sfc", "x") }
        assertEquals("Folder access was revoked — re-add the folder.", e.message)
    }

    @Test fun `stages into a folder named after the crc`() {
        val target = launcher.prepare("content://rom", "Game.sfc", "Game")
        assertEquals(File(tmp.root, "staged/${hex(crc)}/game.sfc"), target.romFile)
    }

    @Test fun `other games' staged folders are cleaned, but not the running game's`() {
        val staged = File(tmp.root, "staged")
        val running = File(staged, "0000ABCD").apply { mkdirs() }
        File(running, "game.sfc").writeText("running rom")
        val old = File(staged, "12345678").apply { mkdirs() }
        File(old, "game.sfc").writeText("old rom")
        val legacy = File(staged, "game.sfc").apply { writeText("plan 1 layout") }
        runningCrc = 0xABCDL
        launcher.prepare("content://rom", "Game.sfc", "Game")
        assertEquals("running rom", File(running, "game.sfc").readText())
        assertFalse(old.exists())
        assertFalse(legacy.exists())
        assertArrayEquals(rom, File(staged, "${hex(crc)}/game.sfc").readBytes())
    }

    @Test fun `stale temp files in the staging folder are swept`() {
        val stale = File(tmp.root, "staged/game123.tmp").apply {
            parentFile!!.mkdirs()
            writeText("junk")
        }
        launcher.prepare("content://rom", "Game.sfc", "Game")
        assertFalse(stale.exists())
    }
}
