package com.kirbyletsgo.snesduo.achievements

import com.kirbyletsgo.snesduo.engine.NativeRa

/** The [NativeRa] calls the app makes (a seam for tests). Threading as documented on [NativeRa]. */
interface RaNative {
    fun init(listener: NativeRa.Listener): Boolean

    fun loginWithPassword(user: String, password: String)

    fun loginWithToken(user: String, token: String)

    fun logout()

    fun loadGame(romPath: String): Boolean

    fun unloadGame()

    fun deliver(id: Int, status: Int, body: ByteArray): Boolean

    fun attachMemory(attached: Boolean)

    fun doFrame()

    fun idle()

    fun reset()

    fun richPresence(): String

    fun achievements(): Array<String?>

    fun summary(): IntArray

    fun userAgentClause(): String
}

/** [RaNative] backed by the real rcheevos client. */
object NativeRaAdapter : RaNative {
    override fun init(listener: NativeRa.Listener) = NativeRa.init(listener)

    override fun loginWithPassword(user: String, password: String) = NativeRa.loginWithPassword(user, password)

    override fun loginWithToken(user: String, token: String) = NativeRa.loginWithToken(user, token)

    override fun logout() = NativeRa.logout()

    override fun loadGame(romPath: String) = NativeRa.loadGame(romPath)

    override fun unloadGame() = NativeRa.unloadGame()

    override fun deliver(id: Int, status: Int, body: ByteArray) = NativeRa.deliver(id, status, body)

    override fun attachMemory(attached: Boolean) = NativeRa.attachMemory(attached)

    override fun doFrame() = NativeRa.doFrame()

    override fun idle() = NativeRa.idle()

    override fun reset() = NativeRa.reset()

    override fun richPresence() = NativeRa.richPresence()

    override fun achievements() = NativeRa.achievements()

    override fun summary() = NativeRa.summary()

    override fun userAgentClause() = NativeRa.userAgentClause()
}
