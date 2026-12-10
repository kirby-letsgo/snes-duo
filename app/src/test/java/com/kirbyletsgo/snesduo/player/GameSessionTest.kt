package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.companion.ScriptFailure
import com.kirbyletsgo.snesduo.companion.runtime.CartMap
import com.kirbyletsgo.snesduo.companion.runtime.CompanionRuntime
import com.kirbyletsgo.snesduo.companion.runtime.PackScriptHost
import com.kirbyletsgo.snesduo.companion.runtime.RuntimeListener
import com.kirbyletsgo.snesduo.companion.runtime.RuntimePack
import com.kirbyletsgo.snesduo.companion.runtime.ScriptResult
import com.kirbyletsgo.snesduo.companion.runtime.WriteDecision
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
        var frames = 0
        var captures = 0
        var history = 0
        var steps = 0
        var sramChecks = 0
        var onFlush: () -> Unit = {}

        override fun reset() {
            resets++
        }

        override fun runFrame(buttons: Int) {
            lastButtons = buttons
            frames++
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

        override fun sramChanged(): Boolean {
            sramChecks++
            return sramDirty
        }

        override fun flushSram(): Boolean {
            flushes++
            onFlush()
            if (flushOk) sramDirty = false
            return flushOk
        }

        override fun rewindCapture(): Boolean {
            captures++
            history++
            return true
        }

        override fun rewindStep(): Boolean {
            if (history == 0) return false
            steps++
            if (history > 1) history--
            return true
        }
    }

    private val core = FakeCore()
    private var now = 0L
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

    // Rewind

    /** A session with rewind on (16 ns frames, judged from the start); its nano clock reads [now]. */
    private fun rewindSession(policy: RewindPolicy = RewindPolicy(frameNanos = 16, warmupFrames = 0)) = GameSession(
        core = core,
        slots = StateSlots(statesDir),
        onSaveError = { errors += it },
        policy = SramFlushPolicy(checkEvery = 1, settleFrames = 2, minGapFrames = 0),
        clock = { 42L },
        rewind = policy,
        nanoClock = { now }
    )

    @Test fun `without rewind nothing is captured and stepping back does nothing`() {
        assertFalse(session.canRewind)
        assertEquals(0, session.rewindInterval)
        repeat(8) { session.runFrame(0) }
        assertEquals(0, core.captures)
        assertFalse(session.rewindStep())
        assertEquals(8, core.frames)
    }

    @Test fun `a snapshot is recorded after every fourth frame`() {
        val rewinding = rewindSession()
        assertTrue(rewinding.canRewind)
        repeat(12) { rewinding.runFrame(0) }
        assertEquals(3, core.captures)
    }

    @Test fun `stepping back restores and draws one frame with no buttons, unseen by the battery save`() {
        val rewinding = rewindSession()
        repeat(8) { rewinding.runFrame(0x10) }
        core.sramDirty = true
        val checks = core.sramChecks
        val frames = core.frames
        assertTrue(rewinding.rewindStep())
        assertEquals(1, core.steps)
        assertEquals(frames + 1, core.frames)
        assertEquals(0, core.lastButtons)
        assertEquals(checks + 1, core.sramChecks) // only the backup check; the flush policy isn't fed
        assertEquals(0, core.flushes)
    }

    @Test fun `stepping back with an empty history runs no frame`() {
        val rewinding = rewindSession()
        assertFalse(rewinding.rewindStep())
        assertEquals(0, core.frames)
    }

    @Test fun `after stepping back the next snapshot waits a full interval`() {
        val rewinding = rewindSession()
        repeat(6) { rewinding.runFrame(0) } // captured at frame 4; 2 frames into the next interval
        assertTrue(rewinding.rewindStep())
        repeat(3) { rewinding.runFrame(0) }
        assertEquals(1, core.captures)
        rewinding.runFrame(0)
        assertEquals(2, core.captures)
    }

    @Test fun `slow capture frames make snapshots less frequent`() {
        val slowCore = object : Core by core {
            override fun runFrame(buttons: Int) {
                core.runFrame(buttons)
                now += 17 // longer than the 16 ns frame
            }
        }
        val rewinding = GameSession(
            slowCore,
            StateSlots(statesDir),
            {},
            rewind = RewindPolicy(frameNanos = 16, window = 4, overLimit = 2, warmupFrames = 0),
            nanoClock = { now }
        )
        repeat(8) { rewinding.runFrame(0) }
        assertEquals(8, rewinding.rewindInterval)
    }

    // Battery save backup

    private val srm by lazy { File(tmp.root, "game.srm") }
    private val bak by lazy { File(tmp.root, "game.srm.bak") }

    /** A rewinding session whose battery save is [srm]; each flush writes [written] to it, like the core does. */
    private fun backupSession(written: String = "new"): GameSession {
        core.onFlush = { if (core.flushOk) srm.writeText(written) }
        return GameSession(
            core = core,
            slots = StateSlots(statesDir),
            onSaveError = { errors += it },
            policy = SramFlushPolicy(checkEvery = 1, settleFrames = 2, minGapFrames = 0),
            clock = { 42L },
            rewind = RewindPolicy(frameNanos = 16, warmupFrames = 0),
            nanoClock = { now },
            batterySave = srm
        )
    }

    @Test fun `the first flush after a rewind step backs up the previous battery save`() {
        srm.writeText("progress")
        val s = backupSession()
        repeat(4) { s.runFrame(0) }
        core.sramDirty = true // the rewound RAM differs from the save on disk
        assertTrue(s.rewindStep())
        s.flushSramIfChanged()
        assertEquals("progress", bak.readText())
        assertEquals("new", srm.readText())
    }

    @Test fun `the first flush after a state load backs up the previous battery save`() {
        srm.writeText("progress")
        val s = backupSession()
        StateSlots(statesDir).write(2, byteArrayOf(7, 8, 9), savedAt = 1L, coreStateSize = 3)
        core.sramDirty = true // the loaded RAM differs from the save on disk
        s.execute(EmuCommand.LoadState(2))
        repeat(3) { s.runFrame(0) } // the policy's own flush
        assertEquals(1, core.flushes)
        assertEquals("progress", bak.readText())
    }

    @Test fun `only the first flush after a rewind is backed up`() {
        srm.writeText("progress")
        val s = backupSession(written = "rewound")
        repeat(4) { s.runFrame(0) }
        core.sramDirty = true
        s.rewindStep()
        s.flushSramIfChanged()
        core.sramDirty = true
        s.flushSramIfChanged()
        assertEquals(2, core.flushes)
        assertEquals("progress", bak.readText())
    }

    @Test fun `flushes without a rewind or load make no backup`() {
        srm.writeText("progress")
        val s = backupSession()
        core.sramDirty = true
        s.flushSramIfChanged()
        assertFalse(bak.exists())
    }

    @Test fun `a failed load or an empty history arms no backup`() {
        srm.writeText("progress")
        val s = backupSession()
        core.sramDirty = true
        assertFalse(s.rewindStep())
        StateSlots(statesDir).write(2, byteArrayOf(7, 8, 9), savedAt = 1L, coreStateSize = 3)
        core.loadOk = false
        s.execute(EmuCommand.LoadState(2))
        s.flushSramIfChanged()
        assertFalse(bak.exists())
    }

    @Test fun `with no battery save on disk there is nothing to back up and the flush still runs`() {
        val s = backupSession()
        repeat(4) { s.runFrame(0) }
        core.sramDirty = true
        s.rewindStep()
        s.flushSramIfChanged()
        assertEquals(1, core.flushes)
        assertFalse(bak.exists())
        assertEquals("new", srm.readText())
    }

    @Test fun `a newer backup replaces the older one after an ordinary in-game save`() {
        srm.writeText("first")
        bak.writeText("ancient")
        var written = "restored"
        val s = backupSession()
        core.onFlush = { srm.writeText(written) }
        repeat(4) { s.runFrame(0) }
        core.sramDirty = true
        s.rewindStep()
        s.flushSramIfChanged()
        assertEquals("first", bak.readText())
        written = "second" // the game saves on its own
        core.sramDirty = true
        s.flushSramIfChanged()
        written = "restored again"
        core.sramDirty = true
        s.rewindStep()
        s.flushSramIfChanged()
        assertEquals("second", bak.readText())
    }

    @Test fun `loading another state while the save on disk is restored keeps the backup of the real save`() {
        srm.writeText("P2") // the game's own latest save
        var written = "P1"
        val s = backupSession()
        core.onFlush = { srm.writeText(written) }
        StateSlots(statesDir).write(1, byteArrayOf(7, 8, 9), savedAt = 1L, coreStateSize = 3)
        StateSlots(statesDir).write(2, byteArrayOf(4, 5, 6), savedAt = 1L, coreStateSize = 3)
        core.sramDirty = true
        s.execute(EmuCommand.LoadState(1))
        s.flushSramIfChanged()
        assertEquals("P2", bak.readText())
        assertEquals("P1", srm.readText())
        written = "P0"
        core.sramDirty = true
        s.execute(EmuCommand.LoadState(2))
        s.flushSramIfChanged()
        assertEquals("P2", bak.readText())
        assertEquals("P0", srm.readText())
    }

    @Test fun `unloading while the save on disk is restored keeps the backup of the real save`() {
        srm.writeText("P2")
        val s = backupSession(written = "P1")
        repeat(8) { s.runFrame(0) }
        core.sramDirty = true
        s.rewindStep()
        s.flushSramIfChanged()
        core.sramDirty = true
        s.rewindStep()
        s.prepareUnload()
        assertEquals("P2", bak.readText())
    }

    @Test fun `a failed flush of restored RAM still counts as restored once it is written`() {
        srm.writeText("P2")
        var written = "P1"
        val s = backupSession()
        core.onFlush = { if (core.flushOk) srm.writeText(written) }
        repeat(8) { s.runFrame(0) }
        core.sramDirty = true
        s.rewindStep()
        core.flushOk = false
        s.flushSramIfChanged() // backs up P2, then the write fails
        core.flushOk = true
        s.flushSramIfChanged() // the retry writes P1
        written = "P0"
        core.sramDirty = true
        s.rewindStep()
        s.flushSramIfChanged()
        assertEquals("P2", bak.readText())
    }

    @Test fun `unloading after a rewind that changed the battery RAM backs up first`() {
        srm.writeText("progress")
        val s = backupSession()
        repeat(4) { s.runFrame(0) }
        core.sramDirty = true
        s.rewindStep()
        s.prepareUnload()
        assertEquals("progress", bak.readText())
        assertEquals(0, core.flushes)
    }

    @Test fun `a rewind or load that brought back the same battery RAM keeps the existing backup`() {
        srm.writeText("progress")
        bak.writeText("rewound past")
        val s = backupSession()
        repeat(4) { s.runFrame(0) }
        assertTrue(s.rewindStep()) // battery RAM clean
        StateSlots(statesDir).write(2, byteArrayOf(7, 8, 9), savedAt = 1L, coreStateSize = 3)
        s.execute(EmuCommand.LoadState(2)) // still clean
        core.sramDirty = true // an ordinary in-game save later
        s.flushSramIfChanged()
        s.prepareUnload()
        assertEquals(1, core.flushes)
        assertEquals("rewound past", bak.readText())
    }

    @Test fun `a later rewind step that changes the battery RAM still arms the backup`() {
        srm.writeText("progress")
        val s = backupSession()
        repeat(8) { s.runFrame(0) }
        s.rewindStep() // clean
        core.sramDirty = true
        s.rewindStep() // crosses an in-game save
        core.sramDirty = true
        s.flushSramIfChanged()
        assertEquals("progress", bak.readText())
    }

    private class CountingHost(private val fail: Throwable? = null) : PackScriptHost {
        val frames = mutableListOf<Long>()
        var unloads = 0

        override fun load(source: ByteArray, packDir: File, cartMap: CartMap, store: Map<String, Any?>): String? = null

        override fun setUi(ui: Map<String, Any?>): String? = null

        override fun update(frame: Long): ScriptResult {
            fail?.let { throw it }
            frames += frame
            return ScriptResult.Ok(null)
        }

        override fun action(name: String, args: List<Any?>, denyReason: String?) = ScriptResult.Ok(null)

        override fun takeStore(): String? = null

        override fun unload() {
            unloads++
        }
    }

    private object Quiet : RuntimeListener {
        override fun onSnapshot(json: String) = Unit

        override fun onActionResult(json: String) = Unit

        override fun onFailure(failure: ScriptFailure?) = Unit

        override fun onStoreChanged(packId: String, json: String) = Unit

        override fun onConsentNeeded(packId: String) = Unit
    }

    private fun companionSession(host: PackScriptHost, listener: RuntimeListener = Quiet): GameSession {
        val runtime = CompanionRuntime(host, listener, fps = { 60.0 })
        runtime.attach(RuntimePack("p", tmp.root, "src".toByteArray(), 30, CartMap.NONE, emptyMap()))
        return GameSession(
            core,
            StateSlots(statesDir),
            { errors += it },
            companion = runtime,
            onCompanionError = { errors += "Companion stopped: ${it.message}" }
        )
    }

    @Test fun `frames drive the companion with a running frame counter`() {
        val host = CountingHost()
        val s = companionSession(host)
        repeat(5) { s.runFrame(0) }
        assertEquals(listOf(1L, 3L, 5L), host.frames) // 60 fps / 30 Hz = every 2 frames
        assertEquals(5L, s.frame)
    }

    @Test fun `a companion that throws is switched off and the game goes on`() {
        val s = companionSession(CountingHost(IllegalStateException("jni broke")))
        s.runFrame(0)
        s.runFrame(0)
        s.idle()
        s.close()
        assertEquals(listOf("Companion stopped: jni broke"), errors)
        assertEquals(2L, s.frame)
    }

    @Test fun `a switched-off companion is unloaded and its window shows a switched-off card`() {
        val host = CountingHost(IllegalStateException("jni broke"))
        val failures = mutableListOf<ScriptFailure?>()
        val listener = object : RuntimeListener by Quiet {
            override fun onFailure(failure: ScriptFailure?) {
                failures += failure
            }
        }
        val s = companionSession(host, listener)
        s.runFrame(0)
        assertEquals(1, host.unloads)
        val card = ScriptFailure(GameSession.COMPANION_SWITCHED_OFF, paused = true, switchedOff = true)
        assertEquals(listOf(card), failures) // no raw exception text on the card
    }

    @Test fun `a missing native library still reports the companion shut down`() {
        var shutdowns = 0
        val listener = object : RuntimeListener by Quiet {
            override fun onShutdown() {
                shutdowns++
            }
        }
        val host = CountingHost(UnsatisfiedLinkError("no snesduo"))
        val s = companionSession(host, listener)
        s.runFrame(0)
        assertEquals(1, shutdowns)
        assertEquals(0, host.unloads) // the host isn't called again
    }

    @Test fun `a missing native library switches the companion off too`() {
        val s = companionSession(CountingHost(UnsatisfiedLinkError("no snesduo")))
        s.runFrame(0)
        s.runFrame(0)
        assertEquals(listOf("Companion stopped: no snesduo"), errors)
    }

    @Test fun `without a companion idle and close do nothing`() {
        val s = GameSession(core, StateSlots(statesDir), { errors += it })
        s.runFrame(0)
        s.idle()
        s.close()
        assertEquals(1L, s.frame)
        assertTrue(errors.isEmpty())
    }

    @Test fun `the companion's first write saves a safety state the load page can load`() {
        var notices = 0
        val runtime = CompanionRuntime(CountingHost(), Quiet, fps = { 60.0 })
        runtime.attach(RuntimePack("p", tmp.root, "src".toByteArray(), 30, CartMap.NONE, emptyMap()))
        runtime.writeDecision = { WriteDecision.Allowed }
        val s = GameSession(
            core,
            StateSlots(statesDir),
            { errors += it },
            clock = { 42L },
            companion = runtime,
            onSafetySaved = { notices++ }
        )
        s.runFrame(0)
        runtime.call("poke", emptyList())
        s.runFrame(0)
        val saved = StateSlots(statesDir).readState(StateSlots.SAFETY)!!
        assertArrayEquals(byteArrayOf(1, 2, 3), saved.payload)
        assertEquals(42L, saved.savedAt)
        assertEquals(1, notices)
        assertEquals(true, execute { r -> EmuCommand.LoadState(StateSlots.SAFETY) { r += it } })
        assertArrayEquals(byteArrayOf(1, 2, 3), core.loaded)
    }

    @Test fun `a failed safety save is reported to the companion and not announced`() {
        var notices = 0
        val host = RecordingHost()
        val runtime = CompanionRuntime(host, Quiet, fps = { 60.0 })
        runtime.attach(RuntimePack("p", tmp.root, "src".toByteArray(), 30, CartMap.NONE, emptyMap()))
        runtime.writeDecision = { WriteDecision.Allowed }
        core.saveOk = false
        val s =
            GameSession(core, StateSlots(statesDir), {
                errors += it
            }, companion = runtime, onSafetySaved = { notices++ })
        s.runFrame(0)
        runtime.call("poke", emptyList())
        s.runFrame(0)
        assertEquals(listOf(CompanionRuntime.SAFETY_SAVE_FAILED), host.denials)
        assertEquals(0, notices)
    }

    @Test fun `the player can't save into the safety states`() {
        assertEquals(false, execute { r -> EmuCommand.SaveState(StateSlots.SAFETY) { r += it } })
        assertEquals(false, execute { r -> EmuCommand.SaveState(StateSlots.SAFETY_PREVIOUS) { r += it } })
        assertNull(StateSlots(statesDir).read(StateSlots.SAFETY))
        assertNull(StateSlots(statesDir).read(StateSlots.SAFETY_PREVIOUS))
    }

    @Test fun `each session's safety save keeps the previous session's, which loads too`() {
        StateSlots(statesDir).write(StateSlots.SAFETY, byteArrayOf(9, 9, 9), savedAt = 1L, coreStateSize = 3)
        val runtime = CompanionRuntime(CountingHost(), Quiet, fps = { 60.0 })
        runtime.attach(RuntimePack("p", tmp.root, "src".toByteArray(), 30, CartMap.NONE, emptyMap()))
        runtime.writeDecision = { WriteDecision.Allowed }
        val s = GameSession(core, StateSlots(statesDir), { errors += it }, clock = { 42L }, companion = runtime)
        s.runFrame(0)
        runtime.call("poke", emptyList())
        s.runFrame(0)
        assertEquals(42L, StateSlots(statesDir).savedAt(StateSlots.SAFETY))
        assertEquals(1L, StateSlots(statesDir).savedAt(StateSlots.SAFETY_PREVIOUS))
        assertEquals(true, execute { r -> EmuCommand.LoadState(StateSlots.SAFETY_PREVIOUS) { r += it } })
        assertArrayEquals(byteArrayOf(9, 9, 9), core.loaded)
    }

    private class RecordingHost : PackScriptHost {
        val denials = mutableListOf<String?>()

        override fun load(source: ByteArray, packDir: File, cartMap: CartMap, store: Map<String, Any?>): String? = null

        override fun setUi(ui: Map<String, Any?>): String? = null

        override fun update(frame: Long): ScriptResult = ScriptResult.Ok(null)

        override fun action(name: String, args: List<Any?>, denyReason: String?): ScriptResult {
            denials += denyReason
            return ScriptResult.Ok(null)
        }

        override fun takeStore(): String? = null

        override fun unload() = Unit
    }
}
