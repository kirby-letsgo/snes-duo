package com.kirbyletsgo.snesduo.library.rom

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RomIdentityTest {
    private val rom = TestRoms.loRom(0x10000)
    private val headered = ByteArray(512) + rom

    private fun zipOf(vararg entries: Pair<String, ByteArray>, charset: Charset = Charsets.UTF_8): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, charset).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** Clears the UTF-8 name flag (bit 11) in each local and central header, as zips from older tools lack it. */
    private fun withoutUtf8Flag(zip: ByteArray): ByteArray {
        val out = zip.copyOf()
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0..out.size - 4) {
            val at = when (buf.getInt(i)) {
                0x04034b50 -> i + 6
                0x02014b50 -> i + 8
                else -> continue
            }
            buf.putShort(at, (buf.getShort(at).toInt() and 0x0800.inv()).toShort())
        }
        return out
    }

    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value

    private fun md5(bytes: ByteArray) =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun read(bytes: ByteArray, name: String) = RomIdentities.read(ByteArrayInputStream(bytes), name)

    private fun names(bytes: ByteArray, name: String) = RomIdentities.names(ByteArrayInputStream(bytes), name)

    @Test fun `a headered smc is described by its name, and its size and checksums without the copier header`() {
        val id = read(headered, "Test Quest (USA).smc")
        assertEquals("Test Quest (USA).smc", id.romName)
        assertEquals(rom.size.toLong(), id.romSize)
        assertEquals("Test Quest (USA).smc", id.containerName)
        assertEquals(crc(rom), id.crc32)
        assertEquals(md5(rom), id.md5)
        assertEquals(RomInspector.inspect(headered).crc32, id.crc32)
    }

    @Test fun `a headered smc in a zip is described by the rom inside, headerless, never by the zip`() {
        val zip = zipOf("readme.txt" to "hi".toByteArray(), "Test Quest (USA).smc" to headered)
        val id = read(zip, "tq.zip")
        assertEquals("Test Quest (USA).smc", id.romName)
        assertEquals(rom.size.toLong(), id.romSize)
        assertNotEquals(zip.size.toLong(), id.romSize)
        assertEquals("tq.zip", id.containerName)
        assertEquals(crc(rom), id.crc32)
        assertEquals(md5(rom), id.md5)
        assertEquals("%08X".format(crc(rom)), id.crcHex)
    }

    @Test fun `names come without hashing, for a zip and a plain file`() {
        assertEquals(RomNames("Test Quest (USA).sfc", "tq.zip"), names(zipOf("Test Quest (USA).sfc" to rom), "tq.zip"))
        assertEquals(RomNames("Test Quest (USA).sfc", "Test Quest (USA).sfc"), names(rom, "Test Quest (USA).sfc"))
    }

    @Test fun `folders inside the zip are dropped from the rom name, either slash`() {
        assertEquals("Test Quest (Japan).sfc", names(zipOf("roms/snes/Test Quest (Japan).sfc" to rom), "a.zip").romName)
        assertEquals("Test Quest (Europe).sfc", names(zipOf("roms\\Test Quest (Europe).sfc" to rom), "a.zip").romName)
    }

    @Test fun `names without the UTF-8 flag are read as UTF-8 when they are, else as ISO-8859-1`() {
        val utf8 = withoutUtf8Flag(zipOf("テスト (Japan).sfc" to rom))
        assertEquals("テスト (Japan).sfc", names(utf8, "a.zip").romName)
        val latin1 = zipOf("Café (France).sfc" to rom, charset = Charsets.ISO_8859_1)
        assertEquals("Café (France).sfc", names(latin1, "a.zip").romName)
        assertEquals("テスト.sfc", names(zipOf("テスト.sfc" to rom), "a.zip").romName) // flag set
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a zip without a rom is refused`() {
        read(zipOf("readme.txt" to ByteArray(4)), "nothing.zip")
    }
}
