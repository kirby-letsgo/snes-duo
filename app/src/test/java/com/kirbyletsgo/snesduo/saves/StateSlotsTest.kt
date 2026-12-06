package com.kirbyletsgo.snesduo.saves

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StateSlotsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val slots by lazy { StateSlots(File(tmp.root, "states")) }

    @Test fun `write then read round-trips the payload and time`() {
        slots.write(3, byteArrayOf(1, 2, 3), savedAt = 1_700_000_000_000L)
        assertArrayEquals(byteArrayOf(1, 2, 3), slots.read(3))
        assertEquals(1_700_000_000_000L, slots.savedAt(3))
        assertEquals("slot3.state", slots.file(3).name)
    }

    @Test fun `empty slots read as null`() {
        assertNull(slots.read(1))
        assertNull(slots.savedAt(1))
    }

    @Test fun `list covers all nine slots`() {
        slots.write(2, byteArrayOf(9), savedAt = 5L)
        val list = slots.list()
        assertEquals((1..9).toList(), list.map { it.slot })
        assertEquals(5L, list[1].savedAt)
        assertTrue(list.filter { it.slot != 2 }.all { it.savedAt == null })
    }

    @Test fun `corrupt or foreign files read as null`() {
        File(tmp.root, "states").mkdirs()
        slots.file(4).writeBytes(byteArrayOf(1, 2, 3))
        assertNull(slots.read(4))
        assertNull(slots.savedAt(4))
        slots.file(5).writeBytes(StateFile.encode(byteArrayOf(1, 2), 7L).copyOf(21)) // truncated payload
        assertNull(slots.read(5))
    }

    @Test fun `overwriting replaces atomically and leaves no temp files`() {
        slots.write(1, byteArrayOf(1), savedAt = 1L)
        slots.write(1, byteArrayOf(2, 2), savedAt = 2L)
        assertArrayEquals(byteArrayOf(2, 2), slots.read(1))
        assertEquals(listOf("slot1.state"), File(tmp.root, "states").list()!!.toList())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `slot zero is rejected`() {
        slots.file(0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `slot ten is rejected`() {
        slots.file(10)
    }

    @Test fun `header layout`() {
        val bytes = StateFile.encode(byteArrayOf(0x55), 0x0102030405060708L)
        assertEquals(StateFile.HEADER_BYTES + 1, bytes.size)
        assertEquals('S'.code.toByte(), bytes[0])
        assertEquals('T'.code.toByte(), bytes[3])
        assertEquals(1.toByte(), bytes[4]) // version, little-endian
        assertEquals(0x08.toByte(), bytes[8]) // savedAt, little-endian
        assertEquals(1.toByte(), bytes[16]) // payload length
        assertEquals(0x55.toByte(), bytes[20])
    }
}
