package com.kirbyletsgo.snesduo.player

import android.util.Log
import com.kirbyletsgo.snesduo.companion.runtime.CompanionRuntime
import com.kirbyletsgo.snesduo.controls.InputMapper
import com.kirbyletsgo.snesduo.engine.NativeCore
import com.kirbyletsgo.snesduo.player.menu.MenuLabels
import com.kirbyletsgo.snesduo.saves.SaveFolders
import com.kirbyletsgo.snesduo.saves.StateSlots
import com.kirbyletsgo.snesduo.settings.GlobalSettings
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What the emulation thread tells its player. All calls arrive on the emulation thread. */
interface EmuEvents {
    /** A new frame is ready to draw. */
    fun onFrame()

    /** The game couldn't start, or stopped; the player should close. */
    fun onError(message: String)

    /** Something worth telling the player while the game keeps running (e.g. a failed battery save). */
    fun onNotice(message: String)

    /** Always the last call: the game is unloaded and its battery save written. */
    fun onExit()

    /** RetroAchievements stopped for the rest of the game ([message] says why); the game goes on. */
    fun onAchievementsStopped(message: String) = onNotice(message)
}

/**
 * Owns the core for one game: loads it, runs frames at the game's rate (faster, muted, while fast-forward is held;
 * stepping back through the rewind history, muted, while rewind is held), feeds audio and video, runs [EmuCommand]s
 * between frames, writes the battery save when it changes and when paused, and unloads the game (writing the save
 * again) when [quit] is called. All NativeCore and AudioOut calls happen on this thread: it reads
 * [InputMapper.fastForward] and [InputMapper.rewind] each frame and applies the speed and mute itself.
 * [rewindBufferMb] is the rewind history's memory budget; 0 turns rewind off. [achievements] runs after every frame
 * and while paused (GameSession), and is closed before the game unloads.
 */
@Suppress("LongParameterList") // all but the first five have defaults
class EmuThread(
    private val romPath: String,
    private val saveDir: File,
    private val input: InputMapper,
    private val frames: FrameExchange,
    private val events: EmuEvents,
    private val rewindBufferMb: Int = 0,
    /** The companion pack's script, run between frames ([GameSession]); null without a companion. */
    private val companion: CompanionRuntime? = null,
    /** RetroAchievements for this game ([GameSession]); null when not logged in. */
    private val achievements: AchievementRuntime? = null,
    /** The ROM's name as the player knows it (its file in the ROM folder), for error messages. */
    private val romName: String = File(romPath).name
) : Thread("emu") {
    @Volatile private var running = true

    @Volatile var paused = false

    /** Speed while fast-forward is held (2..4); the global setting, changed from the quick menu. */
    @Volatile var ffSpeed = GlobalSettings.DEFAULT_FF_SPEED

    private val commands = ConcurrentLinkedQueue<EmuCommand>()

    /** The loop's last mode was rewinding (emulation thread only). */
    private var rewinding = false

    /** The capture slowdown has been logged (emulation thread only). */
    private var degradeLogged = false

    /** Set once the thread stops taking commands; anything posted after that is answered right away. */
    @Volatile private var closed = false

    /**
     * Queues [command] for the emulation thread. Commands run between frames and while paused. Save/load commands
     * that can't run because the game ended get `done(false)`: on this thread before [EmuEvents.onExit], or, when
     * posted after the thread finished, on the posting thread.
     */
    fun post(command: EmuCommand) {
        commands.add(command)
        // poll() hands each command to exactly one caller, so this can't answer a command twice.
        if (closed) failPendingCommands()
    }

    override fun run() {
        try {
            try {
                if (acquireCore()) runGameHoldingCore()
            } finally {
                closed = true
                failPendingCommands()
            }
        } finally {
            runCatching { achievements?.close() } // idempotent: covers a game that never started
            events.onExit()
        }
    }

    private fun runGameHoldingCore() {
        try {
            if (running) runGame()
        } finally {
            CORE.release()
        }
    }

    /**
     * NativeCore is process-global: only one game may use it at a time. Waits for the previous game's thread to
     * release it, but not forever: a hung thread must not hang this player too. False if we quit or gave up.
     */
    private fun acquireCore(): Boolean {
        val start = System.nanoTime()
        try {
            while (!CORE.tryAcquire(ACQUIRE_POLL_MS, TimeUnit.MILLISECONDS)) {
                if (!running) return false
                if (System.nanoTime() - start > TimeUnit.MILLISECONDS.toNanos(ACQUIRE_TIMEOUT_MS)) {
                    events.onError("The previous game is still closing. Restart SNES Duo if this keeps happening.")
                    return false
                }
            }
        } catch (ignored: InterruptedException) {
            return false // quit() while waiting
        }
        return true
    }

    private fun runGame() {
        if (!NativeCore.load(romPath, saveDir.absolutePath)) {
            Log.w(TAG, "The core refused $romName")
            events.onError(
                "Couldn't load $romName. It may not be a SNES ROM, or the file may be damaged: " +
                    "try another copy (.sfc or .smc), then Rescan."
            )
            return
        }
        val fps = NativeCore.fps()
        val session = GameSession(
            NativeCoreAdapter,
            StateSlots(SaveFolders.statesDir(saveDir)),
            events::onNotice,
            rewind = startRewind(fps),
            batterySave = SaveFolders.batterySave(saveDir, File(romPath)),
            companion = companion,
            onCompanionError = {
                Log.w(TAG, "Companion switched off", it)
                events.onNotice(COMPANION_NOTICE)
            },
            onSafetySaved = { events.onNotice(SAFETY_NOTICE) },
            achievements = achievements,
            onAchievementsError = events::onAchievementsStopped
        )
        session.startAchievements(romPath)
        var created: AudioOut? = null
        try {
            val audio = AudioOut().also { created = it }
            val pacer = FramePacer(fps)
            val rewindPacer = FramePacer(REWIND_STEPS_PER_SECOND)
            audio.start()
            while (running) {
                runCommands(session)
                if (paused) {
                    waitWhilePaused(session, audio, pacer)
                } else {
                    runOneFrame(session, audio, pacer, rewindPacer)
                }
            }
        } catch (ignored: InterruptedException) {
            // quit() interrupted a sleep; fall through to unload.
        } catch (
            @Suppress("TooGenericExceptionCaught") e: RuntimeException
        ) {
            // AudioTrack and friends throw runtime exceptions; report them instead of crashing the process.
            Log.e(TAG, "Playback stopped", e)
            events.onError("Playback stopped because of a sound or system error. Start the game again.")
        } finally {
            // Unload first so the battery save is written even if releasing audio throws.
            try {
                runPendingSaves(session)
                session.close() // the script reads game memory: unload it before the game
                session.prepareUnload()
                NativeCore.unload()
            } finally {
                runCatching { created?.release() }
            }
        }
    }

    /**
     * Sets up this game's rewind history. Null when rewind is off, or when the core can't keep one (not enough memory,
     * or no in-process state for this game; the player is told and the game runs without rewind).
     */
    private fun startRewind(fps: Double): RewindPolicy? {
        if (rewindBufferMb <= 0) return null
        if (!NativeCore.rewindConfigure(rewindBufferMb * BYTES_PER_MB)) {
            events.onNotice("Rewind isn't available for this game")
            return null
        }
        return RewindPolicy(frameNanos = (NANOS_PER_SECOND / fps).toLong())
    }

    private fun waitWhilePaused(session: GameSession, audio: AudioOut, pacer: FramePacer) {
        audio.pause()
        // Pausing is when the app may be killed (onStop): get the battery save onto disk now.
        session.flushSramIfChanged()
        while (paused && running) {
            runCommands(session)
            session.idle()
            sleep(PAUSE_POLL_MS)
        }
        if (running) {
            audio.resume()
            pacer.reset()
        }
    }

    private fun runCommands(session: GameSession) {
        while (true) session.execute(commands.poll() ?: return)
    }

    /**
     * The game is ending: carry out save-states still queued (save-then-quit mustn't lose the save) and fail the rest.
     * Never throws, so unload always follows.
     */
    private fun runPendingSaves(session: GameSession) {
        // quit() interrupts the thread; clear it so the save's file IO isn't aborted.
        interrupted()
        while (true) {
            when (val command = commands.poll() ?: return) {
                is EmuCommand.SaveState -> runCatching { session.execute(command) }
                is EmuCommand.LoadState -> GameSession.answer(command.done, false)
                EmuCommand.FlushSram, EmuCommand.Reset -> Unit // unload writes the battery save
            }
        }
    }

    private fun failPendingCommands() {
        while (true) {
            when (val command = commands.poll() ?: return) {
                is EmuCommand.SaveState -> GameSession.answer(command.done, false)
                is EmuCommand.LoadState -> GameSession.answer(command.done, false)
                EmuCommand.FlushSram -> Unit // unload wrote the battery save
                EmuCommand.Reset -> Unit // the game is gone; nothing to reset
            }
        }
    }

    /**
     * One step of play: a frame at the current speed, or, while rewind is held, one step back through the history
     * ([REWIND_STEPS_PER_SECOND] a second; each step goes back [RewindPolicy.interval] frames, so with the usual 4 that
     * is real-time reverse; at the oldest moment each step shows it again). Holding rewind with nothing recorded yet
     * (just after starting, loading a state or resetting) freezes the game: no frame runs until rewind is released.
     */
    private fun runOneFrame(session: GameSession, audio: AudioOut, pacer: FramePacer, rewindPacer: FramePacer) {
        val mode = PlaybackMode.of(input.rewind, session.canRewind, input.fastForward, ffSpeed)
        if (mode.speed != pacer.speed) {
            // Together: the pacer runs faster and battery-save timing stays in wall-clock time.
            pacer.speed = mode.speed
            session.speed = mode.speed
        }
        audio.setMuted(mode.muted) // no-op unless it changed
        if (mode.rewinding != rewinding) {
            // Each clock starts afresh when its mode begins, so neither tries to catch up on the other's time.
            rewinding = mode.rewinding
            pacer.reset()
            rewindPacer.reset()
        }
        val drawn = if (mode.rewinding) {
            // False with an empty history: nothing runs, so the game stays frozen while rewind is held.
            session.rewindStep()
        } else {
            session.runFrame(input.buttonsForFrame())
            logDegrade(session)
            true
        }
        if (drawn && frames.publish()) events.onFrame()
        audio.pump()
        val delay = (if (mode.rewinding) rewindPacer else pacer).delayNanos(System.nanoTime())
        if (delay > 0) sleep(delay / 1_000_000, (delay % 1_000_000).toInt())
    }

    /** Logs, once, the moment captures slowed to every 8th frame to keep full speed (no toast: nothing to do). */
    private fun logDegrade(session: GameSession) {
        if (degradeLogged || session.rewindInterval <= RewindPolicy.BASE_INTERVAL) return
        degradeLogged = true
        Log.i(TAG, "Rewind recorded every ${session.rewindInterval}th frame to keep full speed")
    }

    /**
     * Stops the loop without waiting (the main thread mustn't block on a slow save). The game unloads and writes its
     * save in the background; [EmuEvents.onExit] reports when that's done.
     */
    fun quit() {
        running = false
        interrupt()
        thread(isDaemon = true, name = "emu-watchdog") {
            join(QUIT_TIMEOUT_MS)
            if (isAlive) Log.w(TAG, "Emulation thread did not stop within ${QUIT_TIMEOUT_MS}ms")
        }
    }

    private companion object {
        val SAFETY_NOTICE = "Safety state saved: Load state › ${MenuLabels.SAFETY_NAME}"
        const val COMPANION_NOTICE = "The companion pack stopped after an error. Restart the game to try again."

        val CORE = Semaphore(1)
        const val TAG = "EmuThread"
        const val PAUSE_POLL_MS = 16L
        const val QUIT_TIMEOUT_MS = 2000L
        const val ACQUIRE_POLL_MS = 100L
        const val ACQUIRE_TIMEOUT_MS = 8000L
        const val REWIND_STEPS_PER_SECOND = 15.0
        const val BYTES_PER_MB = 1024L * 1024L
        const val NANOS_PER_SECOND = 1_000_000_000.0
    }
}
