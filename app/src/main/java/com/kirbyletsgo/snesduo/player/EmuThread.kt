package com.kirbyletsgo.snesduo.player

import android.util.Log
import com.kirbyletsgo.snesduo.controls.InputMapper
import com.kirbyletsgo.snesduo.engine.NativeCore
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
}

/**
 * Owns the core for one game: loads it, runs frames at the game's rate (faster, muted, while fast-forward is held),
 * feeds audio and video, runs [EmuCommand]s between frames, writes the battery save when it changes and when paused,
 * and unloads the game (writing the save again) when [quit] is called. All NativeCore and AudioOut calls happen on
 * this thread: it reads [InputMapper.fastForward] each frame and applies the speed and mute itself.
 */
class EmuThread(
    private val romPath: String,
    private val saveDir: File,
    private val input: InputMapper,
    private val frames: FrameExchange,
    private val events: EmuEvents
) : Thread("emu") {
    @Volatile private var running = true

    @Volatile var paused = false

    /** Speed while fast-forward is held (2..4); the global setting, changed from the quick menu. */
    @Volatile var ffSpeed = GlobalSettings.DEFAULT_FF_SPEED

    private val commands = ConcurrentLinkedQueue<EmuCommand>()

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
            events.onError("Couldn't load this ROM")
            return
        }
        val session = GameSession(NativeCoreAdapter, StateSlots(File(saveDir, "states")), events::onNotice)
        var created: AudioOut? = null
        try {
            val audio = AudioOut().also { created = it }
            val pacer = FramePacer(NativeCore.fps())
            audio.start()
            while (running) {
                runCommands(session)
                if (paused) {
                    waitWhilePaused(session, audio, pacer)
                } else {
                    runOneFrame(session, audio, pacer)
                }
            }
        } catch (ignored: InterruptedException) {
            // quit() interrupted a sleep; fall through to unload.
        } catch (
            @Suppress("TooGenericExceptionCaught") e: RuntimeException
        ) {
            // AudioTrack and friends throw runtime exceptions; report them instead of crashing the process.
            events.onError("Playback stopped: ${e.message}")
        } finally {
            // Unload first so the battery save is written even if releasing audio throws.
            try {
                runPendingSaves(session)
                NativeCore.unload()
            } finally {
                runCatching { created?.release() }
            }
        }
    }

    private fun waitWhilePaused(session: GameSession, audio: AudioOut, pacer: FramePacer) {
        audio.pause()
        // Pausing is when the app may be killed (onStop): get the battery save onto disk now.
        session.flushSramIfChanged()
        while (paused && running) {
            runCommands(session)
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

    private fun runOneFrame(session: GameSession, audio: AudioOut, pacer: FramePacer) {
        // Rewind (input.rewind) arrives in Plan 3; holding its button does nothing yet.
        val speed = if (input.fastForward) ffSpeed.coerceIn(GlobalSettings.FF_SPEEDS) else 1
        if (speed != pacer.speed) {
            // Together: the pacer runs faster, battery-save timing stays in wall-clock time, the speaker goes quiet.
            pacer.speed = speed
            session.speed = speed
            audio.setMuted(speed > 1)
        }
        session.runFrame(input.buttonsForFrame())
        if (frames.publish()) events.onFrame()
        audio.pump()
        val delay = pacer.delayNanos(System.nanoTime())
        if (delay > 0) sleep(delay / 1_000_000, (delay % 1_000_000).toInt())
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
        val CORE = Semaphore(1)
        const val TAG = "EmuThread"
        const val PAUSE_POLL_MS = 16L
        const val QUIT_TIMEOUT_MS = 2000L
        const val ACQUIRE_POLL_MS = 100L
        const val ACQUIRE_TIMEOUT_MS = 8000L
    }
}
