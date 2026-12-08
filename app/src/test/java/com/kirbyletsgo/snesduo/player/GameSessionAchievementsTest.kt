package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.saves.StateSlots
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameSessionAchievementsTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeCore : Core {
        var frames = 0
        var resets = 0

        override fun runFrame(buttons: Int) {
            frames++
        }

        override fun reset() {
            resets++
        }

        override fun stateSize() = 3

        override fun saveState(out: ByteArray): Boolean {
            byteArrayOf(1, 2, 3).copyInto(out)
            return true
        }

        override fun loadState(state: ByteArray) = true

        override fun sramChanged() = false

        override fun flushSram() = true

        override fun rewindCapture() = true

        override fun rewindStep() = true
    }

    private class FakeAchievements : AchievementRuntime {
        val calls = mutableListOf<String>()
        var failOn: String? = null

        private fun call(name: String) {
            calls += name
            check(failOn != name) { "boom" }
        }

        override fun start(romPath: String) = call("start:$romPath")

        override fun afterFrame() = call("frame")

        override fun whilePaused() = call("idle")

        override fun onConsoleReset() = call("reset")

        override fun onProgressRestored() = call("restored")

        override fun close() = call("close")
    }

    private val core = FakeCore()
    private val ra = FakeAchievements()
    private val errors = mutableListOf<String>()
    private val session by lazy {
        GameSession(
            core,
            StateSlots(File(tmp.root, "states")),
            onSaveError = {},
            rewind = RewindPolicy(frameNanos = 16, warmupFrames = 0),
            achievements = ra,
            onAchievementsError = { errors += it }
        )
    }

    private fun run(command: (MutableList<Boolean>) -> EmuCommand): Boolean? {
        val results = mutableListOf<Boolean>()
        session.execute(command(results))
        return results.singleOrNull()
    }

    @Test fun `frames and pauses drive the achievements`() {
        session.startAchievements("/staged/game.sfc")
        session.runFrame(0)
        session.idle()
        assertEquals(listOf("start:/staged/game.sfc", "frame", "idle"), ra.calls)
    }

    @Test fun `states save and load as without achievements, and a load means older memory`() {
        assertEquals(true, run { r -> EmuCommand.SaveState(1) { r += it } })
        assertEquals(true, run { r -> EmuCommand.LoadState(1) { r += it } })
        assertEquals(listOf("restored"), ra.calls)
    }

    @Test fun `a console reset tells the achievements`() {
        session.execute(EmuCommand.Reset)
        assertEquals(1, core.resets)
        assertEquals(listOf("reset"), ra.calls)
    }

    @Test fun `rewind works as without achievements, and a step means older memory`() {
        assertTrue(session.canRewind)
        assertTrue(session.rewindStep())
        assertEquals(listOf("restored"), ra.calls)
    }

    @Test fun `failing achievements stop and the game goes on`() {
        ra.failOn = "frame"
        session.runFrame(0)
        session.runFrame(0)
        assertEquals(2, core.frames)
        assertEquals(1, ra.calls.count { it == "frame" })
        assertTrue("close" in ra.calls)
        assertTrue(errors.single().startsWith("Achievements stopped"))
    }

    @Test fun `closing the session closes the achievements`() {
        session.close()
        assertEquals(listOf("close"), ra.calls)
    }
}
