package com.kirbyletsgo.snesduo.saves

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One save-state slot; [savedAt] (epoch millis) is null when the slot is empty. */
data class SlotInfo(val slot: Int, val savedAt: Long?)

/**
 * Save-state file format (little-endian): magic `SDST`, u32 version (1), i64 save time in epoch millis,
 * u32 payload length, then the core's `retro_serialize` blob.
 */
object StateFile {
    const val HEADER_BYTES = 20
    private const val VERSION = 1
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'D'.code.toByte(), 'S'.code.toByte(), 'T'.code.toByte())

    class Decoded(val savedAt: Long, val payload: ByteArray)

    fun encode(payload: ByteArray, savedAt: Long): ByteArray = ByteBuffer.allocate(HEADER_BYTES + payload.size)
        .order(ByteOrder.LITTLE_ENDIAN)
        .put(MAGIC)
        .putInt(VERSION)
        .putLong(savedAt)
        .putInt(payload.size)
        .put(payload)
        .array()

    /** Null for anything that isn't a complete version-1 state file. */
    fun decode(bytes: ByteArray): Decoded? {
        val header = header(bytes) ?: return null
        if (header.second != bytes.size - HEADER_BYTES) return null
        return Decoded(header.first, bytes.copyOfRange(HEADER_BYTES, bytes.size))
    }

    /** The save time from the first [HEADER_BYTES] of [file], without reading the payload. */
    fun readSavedAt(file: File): Long? = try {
        file.inputStream().use { header(readUpTo(it, HEADER_BYTES))?.first }
    } catch (ignored: IOException) {
        null
    }

    private fun readUpTo(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = input.read(buf, read, count - read)
            if (n < 0) break
            read += n
        }
        return buf.copyOf(read)
    }

    /** (savedAt, payload length) from a buffer starting with a header, or null. */
    private fun header(bytes: ByteArray): Pair<Long, Int>? {
        if (bytes.size < HEADER_BYTES) return null
        val b = ByteBuffer.wrap(bytes, 0, HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(MAGIC.size).also { b.get(it) }
        if (!magic.contentEquals(MAGIC) || b.int != VERSION) return null
        val savedAt = b.long
        val length = b.int
        return if (length < 0) null else savedAt to length
    }
}

/** A game's nine save-state slots: `<dir>/slotN.state`, N = 1..9, written atomically. */
class StateSlots(private val dir: File) {
    fun file(slot: Int): File {
        require(slot in SLOTS) { "Slot $slot is not 1..9" }
        return File(dir, "slot$slot.state")
    }

    fun write(slot: Int, payload: ByteArray, savedAt: Long) {
        val target = file(slot)
        dir.mkdirs()
        AtomicFiles.write(target, StateFile.encode(payload, savedAt))
    }

    /** The slot's state blob, or null when it's empty or unreadable. */
    fun read(slot: Int): ByteArray? {
        val f = file(slot)
        if (!f.isFile) return null
        return try {
            StateFile.decode(f.readBytes())?.payload
        } catch (ignored: IOException) {
            null
        }
    }

    fun savedAt(slot: Int): Long? = file(slot).takeIf { it.isFile }?.let(StateFile::readSavedAt)

    fun list(): List<SlotInfo> = SLOTS.map { SlotInfo(it, savedAt(it)) }

    companion object {
        val SLOTS = 1..9
    }
}
