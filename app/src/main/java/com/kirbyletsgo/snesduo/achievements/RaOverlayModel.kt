package com.kirbyletsgo.snesduo.achievements

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RaPopup(val id: Long, val title: String, val text: String?, val badgeUrl: String?, val durationMs: Long)

data class RaBadge(val id: Int, val url: String?)

data class RaProgress(val id: Int, val text: String, val url: String?)

data class RaIndicators(val challenges: List<RaBadge> = emptyList(), val progress: RaProgress? = null)

data class RaOverlayState(val popup: RaPopup? = null, val indicators: RaIndicators = RaIndicators())

/**
 * What the game screen shows for RetroAchievements: one popup at a time (the others wait, at most [MAX_QUEUED]) and
 * the indicators (challenge badges and a progress badge). Thread-safe: events arrive on the
 * emulation and retroachievements threads, [dismiss] on the main thread.
 */
class RaOverlayModel {
    private val lock = Any()
    private val queue = ArrayDeque<RaPopup>()
    private var nextId = 1L
    private var indicators = RaIndicators()
    private val stateFlow = MutableStateFlow(RaOverlayState())

    val state: StateFlow<RaOverlayState> = stateFlow.asStateFlow()

    fun show(title: String, text: String? = null, badgeUrl: String? = null, durationMs: Long = POPUP_MS) =
        synchronized(lock) {
            if (queue.size < MAX_QUEUED) queue.addLast(RaPopup(nextId++, title, text, badgeUrl, durationMs))
            publish()
        }

    /** The popup [id] has been on screen long enough: the next one follows. */
    fun dismiss(id: Long) = synchronized(lock) {
        if (queue.firstOrNull()?.id == id) {
            queue.removeFirst()
            publish()
        }
    }

    fun apply(event: RaEvent) {
        when (event) {
            is RaEvent.Unlocked -> show(event.title, RaTexts.unlocked(event), event.badgeUrl)
            is RaEvent.GameCompleted -> show(RaTexts.COMPLETED, event.title)
            is RaEvent.ServerError -> show(RaTexts.SERVER_ERROR, event.message)
            RaEvent.Disconnected -> show(RaTexts.OFFLINE)
            RaEvent.Reconnected -> show(RaTexts.ONLINE)
            else -> indicate(event)
        }
    }

    private fun indicate(event: RaEvent) = synchronized(lock) {
        indicators = when (event) {
            is RaEvent.Challenge -> challenge(event)
            is RaEvent.Progress -> indicators.copy(progress = RaProgress(event.id, event.progress, event.badgeUrl))
            RaEvent.ProgressHidden -> indicators.copy(progress = null)
            else -> indicators
        }
        publish()
    }

    private fun challenge(e: RaEvent.Challenge): RaIndicators {
        val others = indicators.challenges.filter { it.id != e.id }
        return indicators.copy(challenges = if (e.shown) others + RaBadge(e.id, e.badgeUrl) else others)
    }

    private fun publish() {
        stateFlow.value = RaOverlayState(queue.firstOrNull(), indicators)
    }

    companion object {
        const val POPUP_MS = 4_000L
        const val MAX_QUEUED = 8
    }
}
