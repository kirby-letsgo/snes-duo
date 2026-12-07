package com.kirbyletsgo.snesduo.player.companion

/**
 * The consent question on the game's screen: one at a time. [Host.showing] hears each question as it appears (the
 * player pauses the game, releases held keys and pulls controller focus to the game's window) and null once it's
 * answered. A question asked while one is showing is dropped: the session asks once per wait, so the one on screen
 * answers for the same waiting actions. A player that is finishing answers [ConsentAnswer.NOT_NOW] at once. Each
 * question's answer reaches its asker once. Main thread only.
 */
class ConsentPrompt(private val host: Host) {
    interface Host {
        val finishing: Boolean

        fun showing(request: ConsentRequest?)
    }

    /** The question on screen, whose answer hides it; null when none. */
    var current: ConsentRequest? = null
        private set

    fun ask(request: ConsentRequest) {
        if (host.finishing) {
            request.answer(ConsentAnswer.NOT_NOW)
            return
        }
        if (current != null) return
        var done = false
        val shown = request.copy(answer = { answer ->
            if (!done) {
                done = true
                current = null
                host.showing(null)
                request.answer(answer)
            }
        })
        current = shown
        host.showing(shown)
    }
}
