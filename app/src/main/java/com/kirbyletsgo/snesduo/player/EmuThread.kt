package com.kirbyletsgo.snesduo.player

import android.util.Log
import com.kirbyletsgo.snesduo.engine.NativeCore
import com.kirbyletsgo.snesduo.saves.StateSlots
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Semaphore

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
 * Owns the core for one game: loads it, runs frames at the game's rate, feeds audio and video, runs [EmuCommand]s
 * between frames, writes the battery save when it changes and when paused, and unloads the game (writing the save
 * again) when [quit] is called. All NativeCore calls happen on this thread.
 */
class EmuThread(
    private val romPath: String,
    private val saveDir: File,
    private val input: InputState,
    private val frames: FrameExchange,
    private val events: EmuEvents
) : Thread("emu") {
    @Volatile private var running = true

    @Volatile var paused = false

    private val commands = ConcurrentLinkedQueue<EmuCommand>()

    /**
     * Queues [command] for the emulation thread. Commands run between frames and while paused; save/load commands
     * still queued when the game ends get `done(false)` before [EmuEvents.onExit].
     */
    fun post(command: EmuCommand) {
        commands.add(command)
    }

    override fun run() {
        try {
            // NativeCore is process-global: only one game may use it at a time.
            CORE.acquireUninterruptibly()
            try {
                if (running) runGame()
            } finally {
                CORE.release()
            }
        } finally {
            failPendingCommands()
            events.onExit()
        }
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
        audio.resume()
        pacer.reset()
    }

    private fun runCommands(session: GameSession) {
        while (true) session.execute(commands.poll() ?: return)
    }

    private fun failPendingCommands() {
        while (true) {
            when (val command = commands.poll() ?: return) {
                is EmuCommand.SaveState -> command.done(false)
                is EmuCommand.LoadState -> command.done(false)
                EmuCommand.FlushSram -> Unit // unload wrote the battery save
            }
        }
    }

    private fun runOneFrame(session: GameSession, audio: AudioOut, pacer: FramePacer) {
        session.runFrame(input.buttons)
        if (frames.publish()) events.onFrame()
        audio.pump()
        val delay = pacer.delayNanos(System.nanoTime())
        if (delay > 0) sleep(delay / 1_000_000, (delay % 1_000_000).toInt())
    }

    /** Stops the loop and waits until the game is unloaded and its save written. */
    fun quit() {
        running = false
        interrupt()
        join(QUIT_TIMEOUT_MS)
        if (isAlive) Log.w(TAG, "Emulation thread did not stop within ${QUIT_TIMEOUT_MS}ms")
    }

    private companion object {
        val CORE = Semaphore(1)
        const val TAG = "EmuThread"
        const val PAUSE_POLL_MS = 16L
        const val QUIT_TIMEOUT_MS = 2000L
    }
}
