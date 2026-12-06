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
            !capturing -> if (isUp && ignoreUntilUp.remove(keyCode)) Verdict.SWALLOW else Verdict.PASS
            keyCode in ignoreUntilUp -> {
                if (isUp || fresh) ignoreUntilUp -= keyCode
                // A fresh press of an ignored key (it was released unseen) counts; its release and repeats don't.
                if (fresh) Verdict.DELIVER else Verdict.SWALLOW
            }
            else -> Verdict.DELIVER
        }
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
}
