package com.kirbyletsgo.snesduo.player

import com.kirbyletsgo.snesduo.engine.NativeCore

/** The core calls a [GameSession] makes. Emulation thread only. */
interface Core {
    fun runFrame(buttons: Int)

    /** Presses the console's reset button; battery RAM is kept. */
    fun reset()

    fun stateSize(): Int

    fun saveState(out: ByteArray): Boolean

    fun loadState(state: ByteArray): Boolean

    fun sramChanged(): Boolean

    fun flushSram(): Boolean

    /** Records the current moment in the rewind history; false when rewind is off. */
    fun rewindCapture(): Boolean

    /** Restores the newest recorded moment (see NativeCore.rewindStep); false when there is none. */
    fun rewindStep(): Boolean
}

/** [Core] backed by the real bsnes host. */
object NativeCoreAdapter : Core {
    override fun runFrame(buttons: Int) = NativeCore.runFrame(buttons)

    override fun reset() = NativeCore.reset()

    override fun stateSize(): Int = NativeCore.stateSize()

    override fun saveState(out: ByteArray): Boolean = NativeCore.saveState(out)

    override fun loadState(state: ByteArray): Boolean = NativeCore.loadState(state)

    override fun sramChanged(): Boolean = NativeCore.sramChanged()

    override fun flushSram(): Boolean = NativeCore.flushSram()

    override fun rewindCapture(): Boolean = NativeCore.rewindCapture()

    override fun rewindStep(): Boolean = NativeCore.rewindStep()
}
