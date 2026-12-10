package com.kirbyletsgo.snesduo.settings

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import org.json.JSONObject

/** A RetroAchievements login: the user name and the token the server gave for the password (never the password). */
data class RaLogin(val user: String, val token: String) {
    override fun toString() = "RaLogin(user=$user)" // the token never reaches a log
}

/**
 * The stored RetroAchievements login (Settings › RetroAchievements), encrypted with [cipher] in [file]. That file is
 * in no-backup storage, since the Keystore key wouldn't survive a restore anyway. The file is deleted only when it
 * can never be decrypted (a wrong, invalidated or unrecoverable key, or corrupt contents; a broken key is replaced,
 * see [SealedFile]). A transient Keystore error leaves it for the next try. Blocking IO: call off the main thread.
 */
class RaLoginStore(file: File, cipher: SecretCipher) {
    private val sealed = SealedFile(file, cipher)
    private val lock = Any()
    private var loaded = false
    private var login: RaLogin? = null

    fun load(): RaLogin? = synchronized(lock) {
        if (!loaded) {
            try {
                login = sealed.read(::decode)
                loaded = true
            } catch (ignored: ProviderException) {
                // The Keystore failed for now: keep the file, try again on the next load.
            } catch (ignored: GeneralSecurityException) {
                // Likewise.
            } catch (ignored: IOException) {
                // Likewise.
            }
        }
        login
    }

    fun save(value: RaLogin) = synchronized(lock) {
        val json = JSONObject().put(USER, value.user).put(TOKEN, value.token).toString()
        sealed.write(json.toByteArray(Charsets.UTF_8))
        login = value
        loaded = true
    }

    fun clear() = synchronized(lock) {
        sealed.delete()
        login = null
        loaded = true
    }

    private fun decode(bytes: ByteArray): RaLogin {
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        return RaLogin(json.getString(USER), json.getString(TOKEN))
    }

    private companion object {
        const val USER = "user"
        const val TOKEN = "token"
    }
}
