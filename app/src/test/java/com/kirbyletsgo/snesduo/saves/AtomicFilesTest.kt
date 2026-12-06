package com.kirbyletsgo.snesduo.saves

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AtomicFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `writes a new file`() {
        val f = File(tmp.root, "slot1.state")
        AtomicFiles.write(f, byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), f.readBytes())
    }

    @Test fun `replaces an existing file and leaves no temp files`() {
        val f = File(tmp.root, "game.srm").apply { writeBytes(byteArrayOf(9)) }
        AtomicFiles.write(f, byteArrayOf(4, 5))
        assertArrayEquals(byteArrayOf(4, 5), f.readBytes())
        assertEquals(listOf("game.srm"), tmp.root.list()!!.toList())
    }

    @Test fun `short names work`() {
        val f = File(tmp.root, "a")
        AtomicFiles.write(f, byteArrayOf(7))
        assertArrayEquals(byteArrayOf(7), f.readBytes())
    }

    @Test(expected = IOException::class)
    fun `missing folder fails without creating anything`() {
        AtomicFiles.write(File(tmp.root, "missing/slot1.state"), byteArrayOf(1))
    }

    @Test fun `a stale temp file from a killed process is replaced and removed`() {
        File(tmp.root, ".game.srm.tmp").writeBytes(byteArrayOf(9, 9, 9, 9))
        AtomicFiles.write(File(tmp.root, "game.srm"), byteArrayOf(1))
        assertEquals(listOf("game.srm"), tmp.root.list()!!.toList())
    }
}
