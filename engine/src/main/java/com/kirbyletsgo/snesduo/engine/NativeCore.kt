package com.kirbyletsgo.snesduo.engine

import java.nio.ByteBuffer

/**
 * JNI facade over the native bsnes host. One game at a time, process-wide.
 * Call everything from the emulation thread.
 */
object NativeCore {
    init {
        System.loadLibrary("snesduo")
    }

    /** Loads the ROM file; battery saves live at `<saveDir>/<rom name>.srm` (bsnes's format). */
    external fun load(romPath: String, saveDir: String): Boolean

    /** Unloads the game, writing its battery save atomically. No-op when nothing is loaded. */
    external fun unload()

    /**
     * Writes the battery save now, atomically (temp folder, fsync, rename — the same bytes bsnes writes
     * on unload). False if a file couldn't be written; the previous save is then still intact.
     */
    external fun flushSram(): Boolean

    /**
     * True when battery save RAM changed since it was loaded or last written.
     * Compares all of it: call every few frames.
     */
    external fun sramChanged(): Boolean

    /** Runs one frame with [buttons] (see [SnesButtons]) held on controller 1. */
    external fun runFrame(buttons: Int)

    /** Presses the console's reset button: the game restarts. Battery RAM and the loaded cartridge are kept. */
    external fun reset()

    /**
     * Copies the latest frame (XRGB8888, bytes B,G,R,X, tightly packed) into the direct buffer [dst]
     * and writes its width and height into [size]. False before the first frame or if [dst] is too small.
     */
    external fun copyVideo(dst: ByteBuffer, size: IntArray): Boolean

    /** Frames per second of the loaded game. */
    external fun fps(): Double

    /** Audio rate the caller plays at, including any rate-control nudge. */
    external fun setOutputRate(rate: Double)

    /** Copies up to `out.size / 2` interleaved stereo frames into [out]; returns frames copied. */
    external fun readAudio(out: ShortArray): Int

    external fun stateSize(): Int

    external fun saveState(out: ByteArray): Boolean

    external fun loadState(state: ByteArray): Boolean

    /**
     * Keeps a rewind history for the loaded game in up to [budgetBytes] of memory (0 turns rewind off). False when
     * nothing is loaded or there isn't enough memory (rewind is then off). Loading another game, [reset] and
     * [loadState] empty the history; it is never written to disk.
     */
    external fun rewindConfigure(budgetBytes: Long): Boolean

    /** Records the current moment in the rewind history. False when rewind is off. */
    external fun rewindCapture(): Boolean

    /**
     * Steps back to the newest recorded moment (the oldest one stays once reached). The picture changes when the next
     * frame runs. False when rewind is off or nothing is recorded.
     */
    external fun rewindStep(): Boolean
}
