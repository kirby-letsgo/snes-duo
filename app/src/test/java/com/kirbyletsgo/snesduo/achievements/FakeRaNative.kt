package com.kirbyletsgo.snesduo.achievements

import com.kirbyletsgo.snesduo.engine.NativeRa
import java.util.concurrent.CopyOnWriteArrayList

private const val URL = "https://retroachievements.org/dorequest.php"

/** Stands in for rcheevos: records calls, sends login requests, and raises events when told. */
class FakeRaNative : RaNative {
    var listener: NativeRa.Listener? = null
    val calls = CopyOnWriteArrayList<String>()

    /** (request id, thread name) for every reply handed over. */
    val delivered = CopyOnWriteArrayList<Pair<Int, String>>()
    var onDeliver: (id: Int, status: Int, body: String) -> Unit = { _, _, _ -> }
    var loadOk = true
    var achievementsFlat: Array<String?> = emptyArray()
    var summaryValues = IntArray(5)
    var presence = ""

    /** The native library is missing: [init] throws, as NativeRa's System.loadLibrary would. */
    var failInit = false

    /** The native library breaks after init: [idle] throws. */
    var failIdle = false
    private var nextId = 1

    fun request(post: String) {
        listener!!.onRequest(nextId++, URL, post, "application/x-www-form-urlencoded")
    }

    @Suppress("LongParameterList") // mirrors NativeRa.Listener.onEvent
    fun event(
        type: Int,
        id: Int = 0,
        value: Int = 0,
        value2: Int = 0,
        a: String? = null,
        b: String? = null,
        c: String? = null
    ) {
        listener!!.onEvent(type, id, value, value2, a, b, c)
    }

    fun count(call: String) = calls.count { it == call }

    override fun init(listener: NativeRa.Listener): Boolean {
        if (failInit) throw UnsatisfiedLinkError("no snesduo")
        this.listener = listener
        calls += "init"
        return true
    }

    override fun loginWithPassword(user: String, password: String) {
        calls += "loginPassword:$user"
        request("r=login2&u=$user&p=$password")
    }

    override fun loginWithToken(user: String, token: String) {
        calls += "loginToken:$user"
        request("r=login2&u=$user&t=$token")
    }

    override fun logout() {
        calls += "logout"
    }

    override fun loadGame(romPath: String): Boolean {
        calls += "loadGame:$romPath"
        return loadOk
    }

    override fun unloadGame() {
        calls += "unloadGame"
    }

    override fun deliver(id: Int, status: Int, body: ByteArray): Boolean {
        delivered += id to Thread.currentThread().name
        onDeliver(id, status, String(body))
        return true
    }

    override fun attachMemory(attached: Boolean) {
        calls += "attach:$attached"
    }

    override fun doFrame() {
        calls += "frame"
    }

    override fun idle() {
        calls += "idle"
        if (failIdle) throw UnsatisfiedLinkError("broken")
    }

    override fun reset() {
        calls += "reset"
    }

    override fun richPresence() = presence

    override fun achievements() = achievementsFlat

    override fun summary() = summaryValues

    override fun userAgentClause() = "rcheevos/12.5"
}
