package com.kirbyletsgo.snesduo.library.rom

import java.util.zip.CRC32
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RomInspectorTest {
    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value

    @Test fun `crc and header of a plain rom`() {
        val rom = TestRoms.loRom(spec = HeaderSpec(title = "PLAIN"))
        val info = RomInspector.inspect(rom)
        assertEquals(crc(rom), info.crc32)
        assertEquals("PLAIN", info.header!!.title)
    }

    @Test fun `copier header is ignored for crc and header`() {
        val rom = TestRoms.loRom(spec = HeaderSpec(title = "HEADERED"))
        val info = RomInspector.inspect(ByteArray(512) + rom)
        assertEquals(crc(rom), info.crc32)
        assertEquals("HEADERED", info.header!!.title)
    }

    @Test fun `too small has no header`() {
        assertNull(RomInspector.inspect(ByteArray(1024)).header)
    }
}
