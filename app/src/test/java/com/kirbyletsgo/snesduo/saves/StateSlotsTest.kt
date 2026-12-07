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
        slots.file(5).writeBytes(StateFile.encode(byteArrayOf(1, 2), 7L).copyOf(29)) // truncated payload
        assertNull(slots.read(5))
        assertNull(slots.savedAt(5)) // length doesn't match its header, so not listed either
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
        assertEquals(1.toByte(), bytes[20]) // core state size
        assertEquals(0x55.toByte(), bytes[28])
    }

    @Test fun `a flipped payload byte is rejected on read`() {
        slots.write(1, byteArrayOf(1, 2, 3, 4), savedAt = 9L)
        val f = slots.file(1)
        val bytes = f.readBytes()
        bytes[bytes.size - 1] = 0x7F
        f.writeBytes(bytes)
        assertNull(slots.read(1))
    }

    @Test fun `a file with trailing junk is rejected`() {
        slots.write(1, byteArrayOf(1, 2), savedAt = 9L)
        slots.file(1).appendBytes(byteArrayOf(0))
        assertNull(slots.read(1))
        assertNull(slots.savedAt(1))
    }

    @Test fun `oversized files are rejected without being read`() {
        File(tmp.root, "states").mkdirs()
        slots.file(2).writeBytes(StateFile.encode(ByteArray(1), 1L))
        java.io.RandomAccessFile(slots.file(2), "rw").use {
            it.setLength(StateFile.HEADER_BYTES + StateFile.MAX_PAYLOAD_BYTES + 1L)
        }
        assertNull(slots.read(2))
    }

    @Test fun `core state size is kept`() {
        slots.write(1, byteArrayOf(1, 2), savedAt = 3L, coreStateSize = 99)
        assertEquals(99, slots.readState(1)!!.coreStateSize)
    }

    @Test fun `next and previous slot wrap around 1 to 9`() {
        assertEquals(2, StateSlots.next(1))
        assertEquals(1, StateSlots.next(9))
        assertEquals(8, StateSlots.previous(9))
        assertEquals(9, StateSlots.previous(1))
    }

    @Test fun `the safety state has its own file outside the nine slots`() {
        assertNull(slots.safetyStates().first().savedAt)
        slots.write(StateSlots.SAFETY, byteArrayOf(4), savedAt = 7L)
        assertEquals("pack-safety.state", slots.file(StateSlots.SAFETY).name)
        assertEquals(SlotInfo(StateSlots.SAFETY, 7L), slots.safetyStates().first())
        assertArrayEquals(byteArrayOf(4), slots.read(StateSlots.SAFETY))
        assertTrue(slots.list().none { it.slot == StateSlots.SAFETY })
        assertTrue(StateSlots.SAFETY !in StateSlots.SLOTS)
    }

    @Test fun `a new safety state keeps the last one as the previous session's`() {
        slots.write(StateSlots.SAFETY, byteArrayOf(1), savedAt = 1L)
        slots.rotateSafety()
        assertEquals("pack-safety.prev.state", slots.file(StateSlots.SAFETY_PREVIOUS).name)
        assertArrayEquals(byteArrayOf(1), slots.read(StateSlots.SAFETY_PREVIOUS))
        assertNull(slots.read(StateSlots.SAFETY))
        slots.write(StateSlots.SAFETY, byteArrayOf(2), savedAt = 2L)
        assertEquals(
            listOf(SlotInfo(StateSlots.SAFETY, 2L), SlotInfo(StateSlots.SAFETY_PREVIOUS, 1L)),
            slots.safetyStates()
        )
        slots.rotateSafety()
        slots.rotateSafety() // no current one: the previous one stays
        assertArrayEquals(byteArrayOf(2), slots.read(StateSlots.SAFETY_PREVIOUS))
    }
}
