package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.companion.runtime.CompanionRuntime
import com.kirbyletsgo.snesduo.saves.AtomicFiles
import com.kirbyletsgo.snesduo.saves.StateSlots
import java.io.File
import java.io.IOException

/**
 * One loaded game on the emulation thread: runs frames, keeps the battery save written ([SramFlushPolicy]), records
 * and steps back through the rewind history ([rewind]; null when rewind is off), and carries out [EmuCommand]s.
 * Emulation thread only. [onSaveError] reports a battery save that couldn't be written (the previous one is kept:
 * writes are atomic, and the save stays "changed" so the next flush retries). [nanoClock] times capture frames.
 *
 * Rewinding and loading a state can bring back older battery RAM, which the next flush writes over the battery save.
 * So when a rewind step or a successful state load leaves the battery RAM different from what was last written, the
 * next flush first copies the battery save on disk ([batterySave], when it exists) to `<name>.srm.bak` beside it,
 * replacing any older backup: the progress the player just rewound past is one file rename away. A rewind or load
 * that brought back the same battery RAM arms nothing, so a later ordinary in-game save keeps the existing backup.
 * While the save on disk is itself restored RAM (written by such a flush, with no ordinary in-game save flushed
 * since), a further rewind or load keeps the backup as it is: it already holds the last save the game made itself,
 * which copying the restored one over it would lose. Best effort: a failed copy doesn't stop the flush.
 *
 * The [companion] pack's script runs after each emulated frame (and every [idle] while paused); one that throws is
 * switched off for the rest of the game ([onCompanionError]) and the game goes on. Before the pack's first action
 * that may change the game, the game is saved to the safety state ([StateSlots.SAFETY], then [onSafetySaved]), keeping
 * the previous one; the player loads them like slots. [close] before unloading the game.
 * RetroAchievements ([achievements]) run after each frame and while paused, and start over after a console reset, a
 * state load or a rewind step.
 */
@Suppress("LongParameterList") // all but the first three have defaults; tests inject the clocks and files
class GameSession(
    private val core: Core,
    private val slots: StateSlots,
    private val onSaveError: (String) -> Unit,
    private val policy: SramFlushPolicy = SramFlushPolicy(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val rewind: RewindPolicy? = null,
    private val nanoClock: () -> Long = System::nanoTime,
    private val batterySave: File? = null,
    private var companion: CompanionRuntime? = null,
    /** The companion was switched off after it threw [Throwable] (for the log; the player sees a plain notice). */
    private val onCompanionError: (Throwable) -> Unit = {},
    /** A safety state was saved before the companion's first write (see [StateSlots.SAFETY]). */
    private val onSafetySaved: () -> Unit = {},
    /** RetroAchievements for this game; null when not logged in. */
    private var achievements: AchievementRuntime? = null,
    /** Achievements stopped because their runtime failed (the game goes on). */
    private val onAchievementsError: (String) -> Unit = {}
) {
    private var failing = false

    init {
        companion?.beforeFirstWrite = ::saveSafetyState
    }

    /** A rewind step or state load changed the battery RAM since the last flush: back up the save before writing. */
    private var backupBeforeNextFlush = false

    /** The pending (or failing) flush writes RAM a rewind or load brought back, not one the game saved itself. */
    private var flushingRestored = false

    /** The battery save on disk was written from restored RAM: the backup already holds the game's own last save. */
    private var diskIsRestored = false

    /** Emulated frames per normal-speed frame (fast-forward); keeps battery-save timing in wall-clock time. */
    var speed: Int
        get() = policy.speed
        set(value) {
            policy.speed = value
        }

    /** Emulated frames run so far (the companion's `emu.frame()`). */
    var frame = 0L
        private set

    /** True when this game keeps a rewind history. */
    val canRewind: Boolean get() = rewind != null

    /** Emulated frames between rewind snapshots (4, or 8 after slowing down); 0 when rewind is off. */
    val rewindInterval: Int get() = rewind?.interval ?: 0

    fun runFrame(buttons: Int) {
        val start = nanoClock()
        core.runFrame(buttons)
        val r = rewind
        if (r != null && r.shouldCapture() && core.rewindCapture()) r.recordCapture(nanoClock() - start, speed)
        if (policy.onFrame(core::sramChanged)) flushSram()
        frame++
        withAchievements { it.afterFrame() }
        withCompanion { it.afterFrame(frame) }
    }

    /** Called about every 16 ms while paused: the companion still answers taps. */
    fun idle() {
        withAchievements { it.whilePaused() }
        withCompanion { it.whilePaused(frame) }
    }

    /** The game is loaded: identify it for RetroAchievements (once, before the first frame). */
    fun startAchievements(romPath: String) = withAchievements { it.start(romPath) }

    /** The game is ending: the companion saves its store and unloads its script; achievements stop. Never throws. */
    fun close() {
        withCompanion { it.shutdown() }
        companion = null
        withAchievements { it.close() }
        achievements = null
    }

    /** A companion that throws (or whose native library is missing) is switched off; the game keeps running. */
    private fun withCompanion(block: (CompanionRuntime) -> Unit) {
        val c = companion ?: return
        try {
            block(c)
        } catch (
            @Suppress("TooGenericExceptionCaught") e: RuntimeException
        ) {
            switchOff(c, e, nativeWorks = true)
        } catch (e: LinkageError) {
            switchOff(c, e, nativeWorks = false) // no native library: don't call into it again
        }
    }

    /**
     * Stops [c] for the rest of the game. Best effort: its store is saved and its script unloaded, and its window
     * shows a paused card rather than freezing on the last snapshot.
     */
    private fun switchOff(c: CompanionRuntime, e: Throwable, nativeWorks: Boolean) {
        companion = null
        if (nativeWorks) runCatching { c.shutdown() } else runCatching { c.abandon() }
        runCatching { c.reportStopped(COMPANION_SWITCHED_OFF) }
        onCompanionError(e)
    }

    /**
     * Steps back to the newest snapshot and runs one frame from there with no buttons held, which draws its picture.
     * These frames are invisible to the battery-save policy: rewinding past an in-game save brings back the older
     * battery RAM, which is written once playing on (or pausing) finds it changed, exactly as after loading a state.
     * False when rewind is off or there is nothing to step back to.
     */
    fun rewindStep(): Boolean {
        val r = rewind ?: return false
        if (!core.rewindStep()) return false
        core.runFrame(0)
        r.onRewound()
        armBackupIfChanged()
        withAchievements { it.onProgressRestored() }
        return true
    }

    /** Writes the battery save if it changed since it was last written (pause, quit). */
    fun flushSramIfChanged() {
        if (core.sramChanged()) flushSram()
    }

    /**
     * Unloading the game writes the battery save natively, outside [flushSramIfChanged]: call this just before, so a
     * backup still owed for a rewind or state load is taken when that write will change the save. Never throws.
     */
    fun prepareUnload() {
        if (backupBeforeNextFlush && core.sramChanged()) backUpBatterySave()
    }

    /**
     * Carries out [command]. A slot outside [StateSlots.SLOTS] fails (except loading one of
     * [StateSlots.SAFETY_STATES]), and so does a command its caller [cancelled][EmuCommand.Answered.cancelled]; an
     * exception thrown by `done` is dropped.
     */
    fun execute(command: EmuCommand) {
        if (command is EmuCommand.Answered && command.cancelled) {
            answer(command.done, false)
            return
        }
        when (command) {
            is EmuCommand.SaveState -> answer(command.done, command.slot in StateSlots.SLOTS && saveState(command.slot))
            is EmuCommand.LoadState -> answer(command.done, loadable(command.slot) && loadState(command.slot))
            EmuCommand.FlushSram -> flushSramIfChanged()
            EmuCommand.Reset -> reset()
        }
    }

    private fun loadable(slot: Int) = slot in StateSlots.SLOTS || slot in StateSlots.SAFETY_STATES

    private fun reset() {
        core.reset()
        withAchievements { it.onConsoleReset() }
    }

    /** Achievements that throw (or whose native library is missing) are switched off; the game keeps running. */
    private fun withAchievements(block: (AchievementRuntime) -> Unit) {
        val a = achievements ?: return
        try {
            block(a)
        } catch (
            @Suppress("TooGenericExceptionCaught") e: RuntimeException
        ) {
            stopAchievements(a, e)
        } catch (e: LinkageError) {
            stopAchievements(a, e)
        }
    }

    private fun stopAchievements(a: AchievementRuntime, e: Throwable) {
        achievements = null
        runCatching { a.close() }
        onAchievementsError("Achievements stopped: ${e.message}")
    }

    /**
     * The companion is about to run its first action that may write: keep the game as it is now. The last session's
     * safety state is kept as the previous one first.
     */
    private fun saveSafetyState(): Boolean {
        try {
            slots.rotateSafety()
        } catch (ignored: IOException) {
            // Best effort: the new safety state replaces the old one instead.
        }
        return saveState(StateSlots.SAFETY).also { if (it) onSafetySaved() }
    }

    private fun flushSram() {
        if (backupBeforeNextFlush) backUpBatterySave()
        if (core.flushSram()) {
            failing = false
            diskIsRestored = flushingRestored
            flushingRestored = false
        } else {
            // Report a streak of failures once, not on every retry.
            if (!failing) onSaveError("Couldn't write the battery save; the previous one is kept")
            failing = true
        }
        policy.flushed()
    }

    /**
     * Copies the battery save on disk to `<name>.srm.bak` (atomically), if there is one and it isn't restored RAM
     * itself (see the class comment). Consumes the pending flag.
     */
    private fun backUpBatterySave() {
        backupBeforeNextFlush = false
        flushingRestored = true
        if (diskIsRestored) return
        val save = batterySave ?: return
        try {
            if (save.isFile) AtomicFiles.write(File(save.path + BACKUP_SUFFIX), save.readBytes())
        } catch (ignored: IOException) {
            // Best effort: the flush itself still runs (and keeps its own atomic write).
        }
    }

    private fun saveState(slot: Int): Boolean {
        val size = core.stateSize()
        if (size <= 0) return false
        val blob = ByteArray(size)
        if (!core.saveState(blob)) return false
        return try {
            slots.write(slot, blob, clock(), coreStateSize = size)
            true
        } catch (ignored: IOException) {
            false
        }
    }

    /**
     * Hands the slot's blob to the core unless the slot is empty or corrupt, or was saved by a core whose state size
     * differs from the running one (another bsnes build, or another game's coprocessor layout). The video buffer
     * keeps showing the pre-load picture until the next frame runs. Loading a state also restores the cartridge RAM it
     * was saved with, so the next battery-save flush writes that older RAM over the battery save (normal emulator
     * behaviour); that flush first keeps the previous save as `.srm.bak` (see the class comment).
     */
    private fun loadState(slot: Int): Boolean {
        val state = slots.readState(slot) ?: return false
        if (state.coreStateSize != core.stateSize() || state.payload.size != state.coreStateSize) return false
        if (!core.loadState(state.payload)) return false
        armBackupIfChanged()
        withAchievements { it.onProgressRestored() }
        return true
    }

    /** Owes a backup once the battery RAM differs from the last written save (checked until armed). */
    private fun armBackupIfChanged() {
        if (!backupBeforeNextFlush) backupBeforeNextFlush = core.sramChanged()
    }

    companion object {
        /** Appended to the battery save's name for its backup (`game.srm` -> `game.srm.bak`). */
        const val BACKUP_SUFFIX = ".bak"

        /** The switched-off companion's card says this (the exception itself goes to the log). */
        const val COMPANION_SWITCHED_OFF = "Its script hit an error and was switched off."

        /** Calls a command's callback; a bug in the UI's callback must not take down the emulation thread. */
        fun answer(done: (Boolean) -> Unit, ok: Boolean) {
            runCatching { done(ok) }
        }
    }
}
