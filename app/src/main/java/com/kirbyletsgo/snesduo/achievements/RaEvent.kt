package com.kirbyletsgo.snesduo.achievements

/** sd_ra_event_type in engine/src/main/cpp/sd_ra.h. */
object RaEventType {
    const val LOGIN_OK = 1
    const val LOGIN_FAILED = 2
    const val GAME_LOADED = 3
    const val GAME_FAILED = 4
    const val UNLOCKED = 5
    const val CHALLENGE_SHOW = 6
    const val CHALLENGE_HIDE = 7
    const val PROGRESS = 8
    const val PROGRESS_HIDE = 9

    // 10-14 unused: no leaderboards in softcore (rcheevos 12.5).
    const val GAME_COMPLETED = 15
    const val SERVER_ERROR = 16
    const val DISCONNECTED = 17
    const val RECONNECTED = 18
}

/** rcheevos results (rc_error.h) the app tells apart. */
object RaResult {
    const val NO_GAME_LOADED = -29

    /** A load that was replaced or cancelled reports this ("The requested game is no longer active"). */
    const val ABORTED = -31
    const val NO_RESPONSE = -32
    const val ACCESS_DENIED = -33
    const val INVALID_CREDENTIALS = -34
    const val EXPIRED_TOKEN = -35
}

/** What rcheevos reported, decoded from sd_ra's events ([decode]). */
sealed interface RaEvent {
    class LoginOk(val user: String, val displayName: String, val token: String, val score: Int) : RaEvent {
        override fun toString() = "LoginOk(user=$user)" // the token never reaches a log
    }

    data class LoginFailed(val result: Int, val message: String) : RaEvent

    data class GameLoaded(val gameId: Int, val title: String, val achievements: Int, val unlocked: Int) : RaEvent

    data class GameFailed(val result: Int, val message: String) : RaEvent

    data class Unlocked(
        val id: Int,
        val title: String,
        val description: String,
        val points: Int,
        val badgeUrl: String?
    ) : RaEvent

    data class Challenge(val id: Int, val shown: Boolean, val badgeUrl: String?) : RaEvent

    data class Progress(val id: Int, val title: String, val progress: String, val badgeUrl: String?) : RaEvent

    data object ProgressHidden : RaEvent

    data class GameCompleted(val title: String) : RaEvent

    data class ServerError(val api: String, val message: String) : RaEvent

    data object Disconnected : RaEvent

    data object Reconnected : RaEvent

    companion object {
        /** The event sd_ra reported (fields as in sd_ra.h), or null for one this build can't use. */
        fun decode(
            type: Int,
            id: Int,
            value: Int,
            value2: Int,
            text1: String?,
            text2: String?,
            text3: String?
        ): RaEvent? {
            val texts = Texts(text1.orEmpty(), text2.orEmpty(), text3)
            return when (type) {
                in RaEventType.LOGIN_OK..RaEventType.GAME_FAILED -> session(type, id, value, value2, texts)
                in RaEventType.UNLOCKED..RaEventType.PROGRESS_HIDE -> indicator(type, id, value, texts)
                else -> other(type, texts)
            }
        }
    }
}

private class Texts(val a: String, val b: String, val c: String?)

private fun session(type: Int, id: Int, value: Int, value2: Int, t: Texts): RaEvent? = when (type) {
    RaEventType.LOGIN_OK -> t.c?.let { RaEvent.LoginOk(t.a, t.b, it, value) }
    RaEventType.LOGIN_FAILED -> RaEvent.LoginFailed(value, t.a)
    RaEventType.GAME_LOADED -> RaEvent.GameLoaded(id, t.a, value, value2)
    else -> RaEvent.GameFailed(value, t.a)
}

private fun indicator(type: Int, id: Int, value: Int, t: Texts): RaEvent = when (type) {
    RaEventType.UNLOCKED -> RaEvent.Unlocked(id, t.a, t.b, value, t.c)
    RaEventType.CHALLENGE_SHOW -> RaEvent.Challenge(id, true, t.c)
    RaEventType.CHALLENGE_HIDE -> RaEvent.Challenge(id, false, null)
    RaEventType.PROGRESS -> RaEvent.Progress(id, t.a, t.b, t.c)
    else -> RaEvent.ProgressHidden
}

private fun other(type: Int, t: Texts): RaEvent? = when (type) {
    RaEventType.GAME_COMPLETED -> RaEvent.GameCompleted(t.a)
    RaEventType.SERVER_ERROR -> RaEvent.ServerError(t.a, t.b)
    RaEventType.DISCONNECTED -> RaEvent.Disconnected
    RaEventType.RECONNECTED -> RaEvent.Reconnected
    else -> null
}
