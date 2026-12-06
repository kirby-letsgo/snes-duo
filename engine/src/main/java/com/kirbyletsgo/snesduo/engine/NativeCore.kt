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

    /** Loads the ROM file; battery saves live at `<saveDir>/<rom name>.srm`. */
    external fun load(romPath: String, saveDir: String): Boolean

    /** Unloads the game, writing its battery save. No-op when nothing is loaded. */
    external fun unload()

    /** Runs one frame with [buttons] (see [SnesButtons]) held on controller 1. */
    external fun runFrame(buttons: Int)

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
}
