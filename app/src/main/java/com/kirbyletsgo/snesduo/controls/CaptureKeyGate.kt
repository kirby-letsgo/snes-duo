package com.kirbyletsgo.snesduo.controls

/**
 * Decides what the Controls page does with each raw key event around a press-to-assign capture. Pure.
 * Keys held when a capture starts, or still held when it ends, are swallowed until released, so the press that
 * opened the capture is never the assignment and the BACK that cancelled it doesn't also leave the page.
 */
class CaptureKeyGate {
    enum class Verdict {
        /** Not capturing: the page handles the key as usual. */
        PASS,

        /** Drop it. */
        SWALLOW,

        /** Capturing: feed it to the capture. */
        DELIVER
    }

    private val held = mutableSetOf<Int>()
    private val ignoreUntilUp = mutableSetOf<Int>()

    fun onKey(keyCode: Int, isDown: Boolean, isUp: Boolean, repeatCount: Int, capturing: Boolean): Verdict {
        val fresh = isDown && repeatCount == 0
        if (fresh) held += keyCode
        if (isUp) held -= keyCode
        return when {
            !capturing -> afterCapture(keyCode, isUp, fresh, repeatCount)
            keyCode in ignoreUntilUp -> {
                if (isUp || fresh) ignoreUntilUp -= keyCode
                // A fresh press of an ignored key (it was released unseen) counts; its release and repeats don't.
                if (fresh) Verdict.DELIVER else Verdict.SWALLOW
            }
            else -> Verdict.DELIVER
        }
    }

    /** Keys held through the end of a capture: swallow their repeats and release; a fresh press is normal again. */
    private fun afterCapture(keyCode: Int, isUp: Boolean, fresh: Boolean, repeatCount: Int): Verdict = when {
        isUp -> if (ignoreUntilUp.remove(keyCode)) Verdict.SWALLOW else Verdict.PASS
        fresh -> {
            ignoreUntilUp -= keyCode
            Verdict.PASS
        }
        repeatCount > 0 && keyCode in ignoreUntilUp -> Verdict.SWALLOW
        else -> Verdict.PASS
    }

    fun captureStarted() {
        ignoreUntilUp.clear()
        ignoreUntilUp += held
    }

    fun captureEnded() {
        ignoreUntilUp += held
    }

    fun reset() {
        held.clear()
        ignoreUntilUp.clear()
    }

    companion object {
        private const val FLAG_FALLBACK = 0x400 // KeyEvent.FLAG_FALLBACK

        /**
         * A D-pad key Android made up from a stick or hat (it flags these as fallback events), as opposed to a real
         * D-pad button. A capture ignores these so brushing the stick isn't taken as an assignment. Analog-only
         * triggers likewise can't be captured here; they still work as L2 / R2 in game (InputMapper.onTriggers).
         */
        fun isSynthesizedDpad(keyCode: Int, flags: Int): Boolean =
            (flags and FLAG_FALLBACK) != 0 && keyCode in DPAD_KEYS

        private val DPAD_KEYS = setOf(19, 20, 21, 22, 23) // KEYCODE_DPAD_UP, _DOWN, _LEFT, _RIGHT, _CENTER
    }
}
