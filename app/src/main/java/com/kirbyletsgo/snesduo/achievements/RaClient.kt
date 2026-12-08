package com.kirbyletsgo.snesduo.achievements

import android.util.Log
import com.kirbyletsgo.snesduo.engine.NativeRa
import com.kirbyletsgo.snesduo.settings.RaLogin
import com.kirbyletsgo.snesduo.settings.RaLoginStore
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The player's RetroAchievements account as the app sees it. */
sealed interface RaAccount {
    data object LoggedOut : RaAccount

    data class LoggingIn(val user: String) : RaAccount

    data class LoggedIn(val user: String, val displayName: String, val score: Int) : RaAccount

    /** Not logged in now; [message] says why (shown in Settings). [canRetry]: the stored login was kept. */
    data class Failed(val message: String, val canRetry: Boolean) : RaAccount
}

/**
 * The app's RetroAchievements client (spec §7). Its one thread, "retroachievements" ([executor]), makes every
 * rcheevos call except the emulation thread's ([RaSession]), and hands rcheevos every server reply: [transport]
 * answers on its own threads, the reply is queued, and this thread delivers it ([pump]). The native lock keeps the
 * two threads apart. Nothing goes online unless a login is stored or the player is logging in (spec §9).
 *
 * rcheevos retries unlocks that couldn't be sent (at once, then after 1, 2, 4 … up to 120 s). A running game's frames
 * drive those retries. With no game, this thread calls idle every [tickMs] until they're through. Waiting unlocks
 * live in rcheevos' memory only: they're lost if the process dies, and [logOut] drops them (a retry needs the token).
 */
class RaClient(
    private val native: RaNative,
    private val transport: RaTransport,
    private val logins: RaLoginStore,
    private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { Thread(it, THREAD) },
    private val tickMs: Long = TICK_MS,
    private val log: (String) -> Unit = { Log.w(TAG, it) }
) {
    private val inbox = ConcurrentLinkedQueue<RaReply>()
    private val sessions = CopyOnWriteArrayList<RaSession>()
    private val accountState = MutableStateFlow<RaAccount>(RaAccount.LoggedOut)

    /** The account as Settings shows it. */
    val account: StateFlow<RaAccount> = accountState.asStateFlow()

    @Volatile private var initialized = false

    @Volatile private var loginByToken = false

    @Volatile private var gameAttached = false

    private var ticker: ScheduledFuture<*>? = null // retroachievements thread only

    /** Called by rcheevos with the native lock held: queue work, never call back into it. */
    private val listener = object : NativeRa.Listener {
        override fun onRequest(id: Int, url: String, postData: String?, contentType: String?): Boolean = try {
            transport.send(RaRequest(id, url, postData, contentType), ::receive)
            true
        } catch (
            @Suppress("TooGenericExceptionCaught") e: RuntimeException
        ) {
            log("Couldn't send a request: ${e.javaClass.simpleName}")
            false
        }

        override fun onEvent(
            type: Int,
            id: Int,
            value: Int,
            value2: Int,
            text1: String?,
            text2: String?,
            text3: String?
        ) {
            RaEvent.decode(type, id, value, value2, text1, text2, text3)?.let(::handle)
        }

        override fun onLog(message: String) = log(message)
    }

    /** Creates the native client once (from any thread). */
    @Synchronized
    internal fun ensureInit() {
        if (!initialized) initialized = native.init(listener)
    }

    /** Logs in again with the stored token, if there is one and no login is under way or done. */
    fun restore() = onRaThread {
        val state = accountState.value
        val busy = state is RaAccount.LoggedIn || state is RaAccount.LoggingIn
        val login = if (busy) null else logins.load()
        if (login != null) {
            loginByToken = true
            accountState.value = RaAccount.LoggingIn(login.user)
            native.loginWithToken(login.user, login.token)
        }
    }

    /** Exchanges [password] for a token, which is stored encrypted. The password itself is never kept or logged. */
    fun logIn(user: String, password: String) = onRaThread {
        loginByToken = false
        accountState.value = RaAccount.LoggingIn(user)
        native.loginWithPassword(user, password)
    }

    /**
     * Forgets the login; a running game's achievements stop, and unlocks still waiting to be retried are dropped. Works
     * without the native library too (then there's no native login to end), so the stored login is always forgotten.
     */
    fun logOut() = onRaThread(needsNative = false) {
        if (initialized) native.logout()
        logins.clear()
        stopTicker()
        accountState.value = RaAccount.LoggedOut
        sessions.forEach { it.onLoggedOut() }
    }

    /**
     * A session for the game about to start, or null when no login is stored (then nothing goes online). Starts a
     * token login if needed. Reads the encrypted login: call off the main thread.
     */
    fun openSession(): RaSession? {
        val state = accountState.value
        val known = state is RaAccount.LoggedIn || state is RaAccount.LoggingIn
        if (!known && logins.load() == null) return null
        restore()
        return RaSession(this, native)
    }

    internal fun attach(session: RaSession) {
        ensureInit()
        sessions.add(session)
        gameAttached = true
    }

    internal fun detach(session: RaSession) {
        sessions.remove(session)
        gameAttached = sessions.isNotEmpty()
    }

    private fun onRaThread(needsNative: Boolean = true, block: () -> Unit) {
        executor.execute {
            try {
                if (needsNative) ensureInit()
                block()
            } catch (
                @Suppress("TooGenericExceptionCaught") e: RuntimeException
            ) {
                log("RetroAchievements task failed: ${e.javaClass.simpleName}")
            } catch (e: LinkageError) {
                unavailable(e)
            }
        }
    }

    /**
     * The native library is missing or broken (retroachievements thread): Settings says so instead of waiting on a
     * login that can never finish, and the idle ticker stops. Every later native call fails the same way.
     */
    private fun unavailable(e: LinkageError) {
        log("RetroAchievements isn't available: ${e.javaClass.simpleName}")
        stopTicker()
        accountState.value = RaAccount.Failed(RaTexts.UNAVAILABLE, canRetry = false)
    }

    private fun receive(reply: RaReply) {
        inbox.add(reply)
        onRaThread(block = ::pump)
    }

    /** Hands queued replies to rcheevos (retroachievements thread). */
    private fun pump() {
        while (true) {
            val reply = inbox.poll() ?: return
            native.deliver(reply.id, reply.status, reply.body)
        }
    }

    /** Any thread, native lock held: state changes only; IO and native calls are queued. */
    private fun handle(event: RaEvent) {
        when (event) {
            is RaEvent.LoginOk -> loggedIn(event)
            is RaEvent.LoginFailed -> loginFailed(event)
            RaEvent.Disconnected -> executor.execute(::startTicker)
            RaEvent.Reconnected -> executor.execute(::stopTicker)
            else -> Unit
        }
        sessions.forEach { it.onEvent(event) }
    }

    private fun loggedIn(event: RaEvent.LoginOk) {
        accountState.value = RaAccount.LoggedIn(event.user, event.displayName, event.score)
        val login = RaLogin(event.user, event.token)
        onRaThread { saveLogin(login) }
    }

    private fun loginFailed(event: RaEvent.LoginFailed) {
        val byToken = loginByToken
        val rejected = event.result in REJECTED
        if (rejected && byToken) onRaThread { logins.clear() }
        val message = RaTexts.loginFailed(event.result, event.message, byToken)
        accountState.value = RaAccount.Failed(message, canRetry = byToken && !rejected)
    }

    private fun saveLogin(login: RaLogin) {
        try {
            if (logins.load() != login) logins.save(login)
        } catch (ignored: IOException) {
            log("Couldn't store the RetroAchievements login")
        } catch (ignored: GeneralSecurityException) {
            log("Couldn't store the RetroAchievements login")
        }
    }

    private fun startTicker() {
        if (ticker == null) ticker = executor.scheduleWithFixedDelay(::tick, tickMs, tickMs, TimeUnit.MILLISECONDS)
    }

    private fun stopTicker() {
        ticker?.cancel(false)
        ticker = null
    }

    /** Runs on the retroachievements thread; an error thrown here would silently cancel the schedule. */
    private fun tick() {
        try {
            if (!gameAttached) native.idle()
        } catch (e: LinkageError) {
            unavailable(e)
        }
    }

    private companion object {
        const val TAG = "RetroAchievements"
        const val THREAD = "retroachievements"
        const val TICK_MS = 1_000L
        val REJECTED = setOf(RaResult.INVALID_CREDENTIALS, RaResult.EXPIRED_TOKEN, RaResult.ACCESS_DENIED)
    }
}
