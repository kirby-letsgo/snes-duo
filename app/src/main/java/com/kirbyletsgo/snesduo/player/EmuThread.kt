package com.kirbyletsgo.snesduo.player

import android.util.Log
import com.kirbyletsgo.snesduo.engine.NativeCore
import java.util.concurrent.Semaphore

/**
 * Owns the core for one game: loads it, runs frames at the game's rate, feeds audio and video, and
 * unloads it (writing the battery save) when [quit] is called. All NativeCore calls happen here.
 */
class EmuThread(
    private val romPath: String,
    private val saveDir: String,
    private val input: InputState,
    private val frames: FrameExchange,
    private val onFrame: () -> Unit,
    private val onError: (String) -> Unit
) : Thread("emu") {
    @Volatile private var running = true

    @Volatile var paused = false

    override fun run() {
        // NativeCore is process-global: only one game may use it at a time.
        CORE.acquireUninterruptibly()
        try {
            if (running) runGame()
        } finally {
            CORE.release()
        }
    }

    private fun runGame() {
        if (!NativeCore.load(romPath, saveDir)) {
            onError("Couldn't load this ROM")
            return
        }
        var created: AudioOut? = null
        try {
            val audio = AudioOut().also { created = it }
            val pacer = FramePacer(NativeCore.fps())
            audio.start()
            while (running) {
                if (paused) {
                    waitWhilePaused(audio, pacer)
                } else {
                    runOneFrame(audio, pacer)
                }
            }
        } catch (ignored: InterruptedException) {
            // quit() interrupted a sleep; fall through to unload.
        } catch (
            @Suppress("TooGenericExceptionCaught") e: RuntimeException
        ) {
            // AudioTrack and friends throw runtime exceptions; report them instead of crashing the process.
            onError("Playback stopped: ${e.message}")
        } finally {
            // Unload first so the battery save is written even if releasing audio throws.
            try {
                NativeCore.unload()
            } finally {
                runCatching { created?.release() }
            }
        }
    }

    private fun waitWhilePaused(audio: AudioOut, pacer: FramePacer) {
        audio.pause()
        while (paused && running) sleep(PAUSE_POLL_MS)
        audio.resume()
        pacer.reset()
    }

    private fun runOneFrame(audio: AudioOut, pacer: FramePacer) {
        NativeCore.runFrame(input.buttons)
        if (frames.publish()) onFrame()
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
