// Adapted from gba-duo v1.0.5 (https://github.com/khumam/gba-duo), GPL-3.0-or-later.
package com.kirbyletsgo.snesduo.player.companion

/**
 * Where the companion goes, given the display the game runs on (on the Thor and the Retroid Pocket Duo the game can
 * be opened on either screen). With only one display there is no companion. Pure: [CompanionWindows] feeds it the
 * displays Android reports and logs what it chose, since which displays a device reports isn't known up front.
 */
object CompanionPlacement {
    /** `Display.DEFAULT_DISPLAY`. */
    const val MAIN_DISPLAY = 0

    sealed interface Target {
        /** A Presentation on this secondary display. */
        data class Presentation(val displayId: Int) : Target

        /**
         * CompanionActivity on the main display (a Presentation can't go there). Only ever the main display: a
         * secondary display may not host tasks (the RP Duo's bottom screen can't), and there's no public API to ask.
         * If Android refuses the start anyway, the target is marked failed (CompanionWindows).
         */
        data class Activity(val displayId: Int) : Target

        data object None : Target
    }

    /** What Android says about one display: in `DISPLAY_CATEGORY_PRESENTATION`, and `Display.FLAG_PRIVATE`. */
    data class DisplayFacts(val id: Int, val presentation: Boolean, val private: Boolean)

    /** What to do with the companion's window after a change. */
    sealed interface Step {
        data object Keep : Step

        data object Close : Step

        data class Open(val target: Target) : Step

        /** Close the current window and open one at [target]. */
        data class Replace(val target: Target) : Step
    }

    /**
     * Displays a Presentation may go on, best first: presentation displays, then any other public display. Private
     * displays never. The fallback is deliberate: a built-in second screen might not be flagged as a presentation
     * display. Still to be checked on a device (Thor, RP Duo) using the placement log.
     */
    fun candidates(displays: List<DisplayFacts>): List<Int> =
        displays.filter { !it.private }.sortedBy { !it.presentation }.map { it.id }

    /** Whether a companion (or the shelf) has somewhere to go: at least two public displays. */
    fun hasSecondScreen(displays: List<DisplayFacts>): Boolean = candidates(displays).size >= 2

    /**
     * [ownerDisplayId]: the display of the activity owning the window (the game's, or the library's for its shelf).
     * [presentationDisplayIds]: from [candidates] (may include the owner's own and the main display). [current] is
     * kept while it's still valid so a new display doesn't move the companion; [failed] targets (Android refused
     * them) are skipped. Without [activityFallback] (a window that can only be a Presentation, like the library's
     * second screen) an owner on a secondary display gets [Target.None] rather than [Target.Activity].
     */
    fun choose(
        ownerDisplayId: Int,
        presentationDisplayIds: List<Int>,
        mainDisplayId: Int = MAIN_DISPLAY,
        current: Target = Target.None,
        failed: Set<Target> = emptySet(),
        activityFallback: Boolean = true
    ): Target {
        val usable = presentationDisplayIds.filter { it != ownerDisplayId && it != mainDisplayId }
            .map { Target.Presentation(it) }
            .filter { it !in failed }
        if (current is Target.Presentation && current in usable) return current
        usable.firstOrNull()?.let { return it }
        if (activityFallback && ownerDisplayId != mainDisplayId) {
            Target.Activity(mainDisplayId).takeIf { it !in failed }?.let { return it }
        }
        return Target.None
    }

    /**
     * Counts how often each target's window was lost (Android dismissed or closed it) so re-placing can't loop: the
     * [max]th loss within [windowMs] means give up on that target until [reset] (the game's next start).
     */
    class Retries(private val max: Int = 3, private val windowMs: Long = 10_000) {
        private val losses = HashMap<Target, ArrayDeque<Long>>()

        /** Records a loss at [now] (ms); true when the target should be given up. */
        fun lost(target: Target, now: Long): Boolean {
            val times = losses.getOrPut(target) { ArrayDeque() }
            times.addLast(now)
            while (times.isNotEmpty() && now - times.first() >= windowMs) times.removeFirst()
            return times.size >= max
        }

        fun reset() = losses.clear()
    }

    /** While the game is stopped ([started] false) nothing opens; a window whose place is gone still closes. */
    fun step(current: Target, desired: Target, started: Boolean): Step = when {
        desired == current -> Step.Keep
        current != Target.None && (desired == Target.None || !started) -> Step.Close
        !started -> Step.Keep
        current == Target.None -> Step.Open(desired)
        else -> Step.Replace(desired)
    }
}
