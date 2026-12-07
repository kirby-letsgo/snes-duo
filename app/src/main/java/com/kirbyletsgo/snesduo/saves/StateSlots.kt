package com.kirbyletsgo.snesduo.saves

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

/** One save-state slot; [savedAt] (epoch millis) is null when the slot is empty. */
data class SlotInfo(val slot: Int, val savedAt: Long?)

/**
 * Save-state file format (little-endian): magic `SDST`, u32 version (1), i64 save time in epoch millis,
 * u32 payload length, u32 core state size (what `retro_serialize_size` said when saving), u32 CRC32 of the payload,
 * then the core's `retro_serialize` blob.
 */
object StateFile {
    const val HEADER_BYTES = 28

    /** No SNES core state comes near this; anything bigger is not ours. */
    const val MAX_PAYLOAD_BYTES = 16 * 1024 * 1024
    private const val VERSION = 1
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'D'.code.toByte(), 'S'.code.toByte(), 'T'.code.toByte())

    class Decoded(val savedAt: Long, val coreStateSize: Int, val payload: ByteArray)

    private class Header(val savedAt: Long, val payloadLength: Int, val coreStateSize: Int, val crc: Long)

    fun encode(payload: ByteArray, savedAt: Long, coreStateSize: Int = payload.size): ByteArray =
        ByteBuffer.allocate(HEADER_BYTES + payload.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .put(MAGIC)
            .putInt(VERSION)
            .putLong(savedAt)
            .putInt(payload.size)
            .putInt(coreStateSize)
            .putInt(crc32(payload).toInt())
            .put(payload)
            .array()

    /** Null for anything that isn't a complete, intact version-1 state file. */
    fun decode(bytes: ByteArray): Decoded? {
        val header = header(bytes) ?: return null
        if (header.payloadLength != bytes.size - HEADER_BYTES) return null
        val payload = bytes.copyOfRange(HEADER_BYTES, bytes.size)
        if (crc32(payload) != header.crc) return null
        return Decoded(header.savedAt, header.coreStateSize, payload)
    }

    /**
     * The save time from the first [HEADER_BYTES] of [file], without reading the payload. Null unless the file is
     * exactly as long as its header says (the payload's CRC is only checked when the state is loaded).
     */
    fun readSavedAt(file: File): Long? = try {
        val header = file.inputStream().use { header(readUpTo(it, HEADER_BYTES)) }
        header?.takeIf { file.length() == HEADER_BYTES.toLong() + it.payloadLength }?.savedAt
    } catch (ignored: IOException) {
        null
    }

    private fun crc32(payload: ByteArray): Long = CRC32().apply { update(payload) }.value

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

    private fun header(bytes: ByteArray): Header? {
        if (bytes.size < HEADER_BYTES) return null
        val b = ByteBuffer.wrap(bytes, 0, HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(MAGIC.size).also { b.get(it) }
        if (!magic.contentEquals(MAGIC) || b.int != VERSION) return null
        val savedAt = b.long
        val length = b.int
        val coreSize = b.int
        val crc = b.int.toLong() and 0xFFFFFFFFL
        return if (length < 0 || length > MAX_PAYLOAD_BYTES) null else Header(savedAt, length, coreSize, crc)
    }
}

/**
 * A game's nine save-state slots: `<dir>/slotN.state`, N = 1..9, written atomically. Two more states the player can
 * load but not save to: [SAFETY] (`<dir>/pack-safety.state`), made before a companion pack first changes the game in
 * a play session, and [SAFETY_PREVIOUS] (`<dir>/pack-safety.prev.state`), the one before it ([rotateSafety]).
 */
class StateSlots(private val dir: File) {
    fun file(slot: Int): File {
        if (slot == SAFETY) return File(dir, "pack-safety.state")
        if (slot == SAFETY_PREVIOUS) return File(dir, "pack-safety.prev.state")
        require(slot in SLOTS) { "Slot $slot is not 1..9" }
        return File(dir, "slot$slot.state")
    }

    fun write(slot: Int, payload: ByteArray, savedAt: Long, coreStateSize: Int = payload.size) {
        val target = file(slot)
        dir.mkdirs()
        AtomicFiles.write(target, StateFile.encode(payload, savedAt, coreStateSize))
    }

    /** The slot's state blob, or null when it's empty or unreadable. */
    fun read(slot: Int): ByteArray? = readState(slot)?.payload

    /** The slot's decoded state (blob, time, core state size), or null when empty, corrupt or oversized. */
    fun readState(slot: Int): StateFile.Decoded? {
        val f = file(slot)
        if (!f.isFile || f.length() > StateFile.HEADER_BYTES + StateFile.MAX_PAYLOAD_BYTES) return null
        return try {
            StateFile.decode(f.readBytes())
        } catch (ignored: IOException) {
            null
        }
    }

    fun savedAt(slot: Int): Long? = file(slot).takeIf { it.isFile }?.let(StateFile::readSavedAt)

    fun list(): List<SlotInfo> = SLOTS.map { SlotInfo(it, savedAt(it)) }

    /** The safety states' save times (null when there is none), newest first. */
    fun safetyStates(): List<SlotInfo> = SAFETY_STATES.map { SlotInfo(it, savedAt(it)) }

    /**
     * Before a new safety state is saved: the current one becomes [SAFETY_PREVIOUS] (replacing it), so a bad change
     * in one session can still be undone from the next. Nothing happens when there is no current one.
     */
    fun rotateSafety() {
        val current = file(SAFETY)
        if (!current.isFile) return
        Files.move(
            current.toPath(),
            file(SAFETY_PREVIOUS).toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE
        )
    }

    companion object {
        val SLOTS = 1..9

        /** The state saved before a companion pack's first change to the game in a play session. */
        const val SAFETY = -1

        /** The safety state of the session before ([rotateSafety]). */
        const val SAFETY_PREVIOUS = -2

        /** The states the player can load but never save to (nor reach with hotkeys). */
        val SAFETY_STATES = listOf(SAFETY, SAFETY_PREVIOUS)

        fun next(slot: Int): Int = if (slot >= SLOTS.last) SLOTS.first else slot + 1

        fun previous(slot: Int): Int = if (slot <= SLOTS.first) SLOTS.last else slot - 1
    }
}
