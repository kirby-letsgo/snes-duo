package com.kirbyletsgo.snesduo.secondscreen

/**
 * Runs [action] once: when a frame commit is reported ([onFrameCommitted], which may come off the main thread, so it
 * hops through [post]) or when the timeout [arm]ed through [postDelayed] fires, whichever comes first. [post] and
 * [postDelayed] run on the main thread; a Handler in the app, lists in tests.
 */
class FirstFrameGate(
    private val post: (Runnable) -> Unit,
    private val postDelayed: (Runnable, Long) -> Unit,
    private val action: () -> Unit
) {
    private var done = false

    fun arm(timeoutMs: Long) = postDelayed(Runnable(::fire), timeoutMs)

    fun onFrameCommitted() = post(Runnable(::fire))

    private fun fire() {
        if (done) return
        done = true
        action()
    }
}
