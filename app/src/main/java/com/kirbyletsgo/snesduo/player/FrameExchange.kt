package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.engine.NativeCore
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Double buffer between the emulation thread (writes frames) and the GL thread (uploads them). */
class FrameExchange {
    private val lock = Any()
    private var back = allocate()
    private var front = allocate()
    private val backSize = IntArray(2)
    private var frontWidth = 0
    private var frontHeight = 0

    /** Emulation thread: copies the core's latest frame in. False if there was none. */
    fun publish(): Boolean {
        back.clear()
        if (!NativeCore.copyVideo(back, backSize)) return false
        synchronized(lock) {
            val t = front
            front = back
            back = t
            frontWidth = backSize[0]
            frontHeight = backSize[1]
        }
        return true
    }

    /** GL thread: runs [block] with the newest frame (buffer positioned at 0), if any. */
    fun consume(block: (ByteBuffer, Int, Int) -> Unit) {
        synchronized(lock) {
            if (frontWidth == 0) return
            front.position(0)
            block(front, frontWidth, frontHeight)
        }
    }

    private companion object {
        /** Largest bsnes frame at 1x: 512 x 480 hi-res interlaced with overscan. */
        const val MAX_BYTES = 512 * 480 * 4

        fun allocate(): ByteBuffer = ByteBuffer.allocateDirect(MAX_BYTES).order(ByteOrder.nativeOrder())
    }
}
