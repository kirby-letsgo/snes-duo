package com.kirbyletsgo.snesduo.companion.runtime

/**
 * Whether a pack's actions may change game memory (spec §4 "Memory-write consent"). The checks run in the app and
 * the native sandbox, never in the pack: the reason reaches Lua as `mem.write*`'s second result.
 */
object WritePolicy {
    const val NO_PERMISSION = "This pack doesn't ask to change games"
    const val HARDCORE = "Not while RetroAchievements hardcore is on"
    const val SETTING_OFF = "Turn on Settings › Packs can change games"
    const val NOT_ALLOWED = "Not allowed for this game (Game settings › Ask again)"

    /** The player put the question off ([CompanionRuntime.refuseWaiting]); the next tap asks again. */
    const val NOT_ANSWERED = "Not answered yet: tap again to be asked"

    /** [consent]: the stored answer for this pack and game, null when the player hasn't been asked. */
    fun decide(canWrite: Boolean, settingOn: Boolean, consent: Boolean?, hardcore: Boolean): WriteDecision = when {
        !canWrite -> WriteDecision.Denied(NO_PERMISSION)
        hardcore -> WriteDecision.Denied(HARDCORE)
        !settingOn -> WriteDecision.Denied(SETTING_OFF)
        consent == null -> WriteDecision.Ask
        !consent -> WriteDecision.Denied(NOT_ALLOWED)
        else -> WriteDecision.Allowed
    }
}
