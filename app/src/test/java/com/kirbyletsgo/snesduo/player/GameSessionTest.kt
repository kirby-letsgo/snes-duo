package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.saves.StateSlots
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameSessionTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeCore : Core {
        var state = byteArrayOf(1, 2, 3)
        var saveOk = true
        var loadOk = true
        var loaded: ByteArray? = null
        var sramDirty = false
        var flushOk = true
        var flushes = 0
        var lastButtons = -1
        var resets = 0

        override fun reset() {
            resets++
        }

        override fun runFrame(buttons: Int) {
            lastButtons = buttons
        }

        override fun stateSize() = state.size

        override fun saveState(out: ByteArray): Boolean {
            state.copyInto(out)
            return saveOk
        }

        override fun loadState(state: ByteArray): Boolean {
            loaded = state
            return loadOk
        }

        override fun sramChanged() = sramDirty

        override fun flushSram(): Boolean {
            flushes++
            if (flushOk) sramDirty = false
            return flushOk
        }
    }

    private val core = FakeCore()
    private val errors = mutableListOf<String>()
    private val statesDir by lazy { File(tmp.root, "states") }
    private val session by lazy {
        GameSession(
            core = core,
            slots = StateSlots(statesDir),
            onSaveError = { errors += it },
            policy = SramFlushPolicy(checkEvery = 1, settleFrames = 2, minGapFrames = 0),
            clock = { 42L }
        )
    }

    private fun execute(command: (MutableList<Boolean>) -> EmuCommand): Boolean? {
        val results = mutableListOf<Boolean>()
        session.execute(command(results))
        return results.singleOrNull()
    }

    @Test fun `save state writes the core's blob with the time and core state size`() {
        assertEquals(true, execute { r -> EmuCommand.SaveState(4) { r += it } })
        val saved = StateSlots(statesDir).readState(4)!!
        assertArrayEquals(byteArrayOf(1, 2, 3), saved.payload)
        assertEquals(42L, saved.savedAt)
        assertEquals(3, saved.coreStateSize)
    }

    @Test fun `save state fails when the core has no state`() {
        core.state = ByteArray(0)
        assertEquals(false, execute { r -> EmuCommand.SaveState(1) { r += it } })
        assertNull(StateSlots(statesDir).read(1))
    }

    @Test fun `save state fails when the core refuses`() {
        core.saveOk = false
        assertEquals(false, execute { r -> EmuCommand.SaveState(1) { r += it } })
        assertNull(StateSlots(statesDir).read(1))
    }

    @Test fun `save state fails when the file can't be written`() {
        statesDir.writeText("not a folder")
        assertEquals(false, execute { r -> EmuCommand.SaveState(1) { r += it } })
    }

    @Test fun `load state hands the slot's blob to the core`() {
        StateSlots(statesDir).write(2, byteArrayOf(7, 8, 9), savedAt = 1L, coreStateSize = 3)
        assertEquals(true, execute { r -> EmuCommand.LoadState(2) { r += it } })
        assertArrayEquals(byteArrayOf(7, 8, 9), core.loaded)
    }

    @Test fun `load state reports the core refusing the blob`() {
        StateSlots(statesDir).write(2, byteArrayOf(7, 8, 9), savedAt = 1L, coreStateSize = 3)
        core.loadOk = false
        assertEquals(false, execute { r -> EmuCommand.LoadState(2) { r += it } })
    }

    @Test fun `loading an empty slot fails without touching the core`() {
        assertEquals(false, execute { r -> EmuCommand.LoadState(9) { r += it } })
        assertNull(core.loaded)
    }

    @Test fun `a state from a different core state size is not handed to the core`() {
        StateSlots(statesDir).write(3, byteArrayOf(7, 8, 9), savedAt = 1L, coreStateSize = 4)
        assertEquals(false, execute { r -> EmuCommand.LoadState(3) { r += it } })
        assertNull(core.loaded)
    }

    @Test fun `a corrupt slot fails without touching the core`() {
        statesDir.mkdirs()
        StateSlots(statesDir).file(5).writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(false, execute { r -> EmuCommand.LoadState(5) { r += it } })
        assertNull(core.loaded)
    }

    @Test fun `frames pass buttons and flush when the policy says so`() {
        core.sramDirty = true
        session.runFrame(0x123)
        assertEquals(0x123, core.lastButtons)
        assertEquals(0, core.flushes) // seen dirty, not settled yet
        session.runFrame(0)
        session.runFrame(0)
        assertEquals(1, core.flushes)
        assertFalse(core.sramDirty)
    }

    @Test fun `a failed flush is reported`() {
        core.sramDirty = true
        core.flushOk = false
        repeat(3) { session.runFrame(0) }
        assertEquals(1, core.flushes)
        assertEquals(1, errors.size)
        assertTrue(errors.single().contains("battery save"))
    }

    @Test fun `flush on demand only writes a changed save`() {
        session.execute(EmuCommand.FlushSram)
        assertEquals(0, core.flushes)
        core.sramDirty = true
        session.flushSramIfChanged()
        assertEquals(1, core.flushes)
    }

    @Test fun `only the first failure of a streak is reported`() {
        core.sramDirty = true
        core.flushOk = false
        session.flushSramIfChanged()
        session.flushSramIfChanged()
        assertEquals(2, core.flushes)
        assertEquals(1, errors.size)
        core.flushOk = true
        session.flushSramIfChanged()
        core.sramDirty = true
        core.flushOk = false
        session.flushSramIfChanged()
        assertEquals(2, errors.size)
    }

    @Test fun `an invalid slot fails instead of throwing`() {
        assertEquals(false, execute { r -> EmuCommand.SaveState(0) { r += it } })
        assertEquals(false, execute { r -> EmuCommand.LoadState(10) { r += it } })
    }

    @Test fun `a throwing done callback does not escape execute`() {
        session.execute(EmuCommand.SaveState(1) { error("callback bug") })
        session.execute(EmuCommand.LoadState(1) { error("callback bug") })
        assertTrue(StateSlots(statesDir).file(1).isFile)
    }

    @Test fun `reset command resets the core`() {
        session.execute(EmuCommand.Reset)
        assertEquals(1, core.resets)
    }

    @Test fun `fast-forward speed stretches the battery-save timing to wall-clock time`() {
        core.sramDirty = true
        session.speed = 2
        repeat(5) { session.runFrame(0) }
        assertEquals(0, core.flushes) // at speed 1 this flushes on frame 3
        session.runFrame(0)
        assertEquals(1, core.flushes)
    }

    @Test fun `a cancelled save does not run and answers false`() {
        val results = mutableListOf<Boolean>()
        val command = EmuCommand.SaveState(2) { results += it }.apply { cancelled = true }
        session.execute(command)
        assertEquals(listOf(false), results)
        assertFalse(StateSlots(statesDir).file(2).exists())
    }

    @Test fun `a cancelled load does not touch the core`() {
        session.execute(EmuCommand.SaveState(3))
        val results = mutableListOf<Boolean>()
        session.execute(EmuCommand.LoadState(3) { results += it }.apply { cancelled = true })
        assertEquals(listOf(false), results)
        assertNull(core.loaded)
    }
}
