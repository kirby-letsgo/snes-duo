package com.kirbyletsgo.snesduo.engine

/**
 * JNI facade over the RetroAchievements client (rcheevos rc_client, sd_ra.c). One client per process. Every call is
 * thread-safe (one native lock). [attachMemory], [loadGame], [doFrame], [reset], [richPresence], [unloadGame] and
 * [idle] with a game belong to the emulation thread between frames, because they read the game's memory. Listener
 * calls arrive on the calling thread with that lock held: they must return quickly and never call back into NativeRa.
 */
object NativeRa {
    init {
        System.loadLibrary("snesduo")
    }

    interface Listener {
        /**
         * Send this request (POST [postData] when not null, else GET) and answer it with [deliver] later, from another
         * call. False when it can't be sent. [postData] may carry the password or the token: never log it.
         */
        fun onRequest(id: Int, url: String, postData: String?, contentType: String?): Boolean

        /** An sd_ra_event (types: sd_ra.h). */
        fun onEvent(type: Int, id: Int, value: Int, value2: Int, text1: String?, text2: String?, text3: String?)

        /** A warning or error from rcheevos (never holds the password or token). */
        fun onLog(message: String)
    }

    // SD_RA_STATUS_* in sd_ra.h: a reply status when no HTTP answer came back.
    const val STATUS_CLIENT_ERROR = -1
    const val STATUS_RETRYABLE = -2

    /** Creates the client once, softcore only (hardcore is never on); later calls keep the first listener. */
    external fun init(listener: Listener): Boolean

    /**
     * The native copy of [password] is wiped once rcheevos has it. rcheevos' own request buffer and this JVM String
     * can't be wiped; neither is stored or logged.
     */
    external fun loginWithPassword(user: String, password: String)

    external fun loginWithToken(user: String, token: String)

    external fun logout()

    external fun loggedIn(): Boolean

    /** Hashes the staged ROM file at [romPath] (RetroAchievements' SNES hash) and starts loading its achievements. */
    external fun loadGame(romPath: String): Boolean

    external fun unloadGame()

    /** Answers request [id] with an HTTP status (or a STATUS_*) and the raw body. False when it isn't waiting. */
    external fun deliver(id: Int, status: Int, body: ByteArray?): Boolean

    external fun attachMemory(attached: Boolean)

    external fun doFrame()

    external fun idle()

    external fun reset()

    external fun richPresence(): String

    /**
     * Nine strings per achievement: id, points, "1"/"0" unlocked, group, title, description, progress, percent,
     * badge URL.
     */
    external fun achievements(): Array<String?>

    /** [gameId, achievements, unlocked, points, pointsUnlocked]; all 0 without a known game. */
    external fun summary(): IntArray

    /** "rcheevos/12.5" for the User-Agent. */
    external fun userAgentClause(): String
}
