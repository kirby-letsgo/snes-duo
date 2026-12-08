package com.kirbyletsgo.snesduo.achievements

/** Everything RetroAchievements says to the player. */
object RaTexts {
    const val PRIVACY_NOTE =
        "RetroAchievements is optional. SNES Duo goes online for it only while you're logged in: it sends your " +
            "user name and login token, a checksum of the game you play, your unlocks and what's happening in the " +
            "game (rich presence) to retroachievements.org. Your password is sent once to log in and never stored."
    const val SOFTCORE_NOTE =
        "Unlocks are casual (softcore): rewind, save states, fast-forward and companion packs all keep working " +
            "while you play. SNES Duo has no hardcore mode."
    const val EXPIRED = "Your RetroAchievements login has expired. Log in again."
    const val NO_CONNECTION = "Couldn't reach RetroAchievements. Check the connection and try again."
    const val CANT_READ_ROM = "Achievements are off: the game file couldn't be read"
    const val OFFLINE_START = "Achievements are off for this game: RetroAchievements couldn't be reached"
    const val LOGGED_OUT = "Achievements are off: logged out of RetroAchievements"
    const val OFFLINE = "Offline: unlocks are kept and sent later"
    const val ONLINE = "Back online: waiting unlocks were sent"
    const val SERVER_ERROR = "RetroAchievements error"
    const val LOADING = "Loading achievements…"
    const val UNAVAILABLE = "RetroAchievements isn't available"

    fun loginFailed(result: Int, message: String, byToken: Boolean): String = when (result) {
        RaResult.INVALID_CREDENTIALS -> if (byToken) EXPIRED else "Wrong user name or password"
        RaResult.EXPIRED_TOKEN -> EXPIRED
        RaResult.NO_RESPONSE -> NO_CONNECTION
        else -> message.ifBlank { "Couldn't log in to RetroAchievements" }
    }

    /** Why this game has no achievements when the session's token login failed. */
    fun loginFailedAtStart(result: Int, message: String): String = when (result) {
        RaResult.NO_RESPONSE -> OFFLINE_START
        else -> "Achievements are off for this game: ${loginFailed(result, message, byToken = true)}"
    }

    fun gameFailed(result: Int, message: String): String = when (result) {
        RaResult.NO_GAME_LOADED -> "This game version isn't on RetroAchievements"
        RaResult.NO_RESPONSE -> OFFLINE_START
        else -> "Achievements are off for this game: ${message.ifBlank { SERVER_ERROR }}"
    }

    /** The popup line when a game's achievements load. */
    fun loaded(achievements: Int, unlocked: Int): String = when (achievements) {
        0 -> "No achievements for this game yet"
        else -> "$unlocked of $achievements achievements unlocked"
    }

    /** The Achievements page's header from NativeRa.summary(): [gameId, total, unlocked, points, pointsUnlocked]. */
    fun summary(s: IntArray): String = "${s[2]} of ${s[1]} unlocked · ${s[4]} of ${s[3]} points"

    fun unlocked(e: RaEvent.Unlocked): String =
        if (e.description.isBlank()) "${e.points} points" else "${e.description} · ${e.points} points"

    const val COMPLETED = "Game completed"
}
