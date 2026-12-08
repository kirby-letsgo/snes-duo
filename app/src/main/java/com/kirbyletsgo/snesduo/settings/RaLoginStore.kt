package com.kirbyletsgo.snesduo.settings

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.kirbyletsgo.snesduo.saves.AtomicFiles
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import org.json.JSONException
import org.json.JSONObject

/** A RetroAchievements login: the user name and the token the server gave for the password (never the password). */
data class RaLogin(val user: String, val token: String) {
    override fun toString() = "RaLogin(user=$user)" // the token never reaches a log
}

/**
 * The stored RetroAchievements login (Settings › RetroAchievements), encrypted with [cipher] in [file]. That file is
 * in no-backup storage, since the Keystore key wouldn't survive a restore anyway. The file is deleted only when it
 * can never be decrypted (a wrong or invalidated key, or corrupt contents). A transient Keystore error leaves it for
 * the next try. Blocking IO: call off the main thread.
 */
class RaLoginStore(private val file: File, private val cipher: SecretCipher) {
    private val lock = Any()
    private var loaded = false
    private var login: RaLogin? = null

    fun load(): RaLogin? = synchronized(lock) {
        if (!loaded) {
            try {
                login = read()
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
        file.parentFile?.mkdirs()
        val json = JSONObject().put(USER, value.user).put(TOKEN, value.token).toString()
        AtomicFiles.write(file, cipher.encrypt(json.toByteArray(Charsets.UTF_8)))
        login = value
        loaded = true
    }

    fun clear() = synchronized(lock) {
        file.delete()
        login = null
        loaded = true
    }

    /** Lets transient errors through; forgets the login only when the file can never be decrypted. */
    private fun read(): RaLogin? {
        if (!file.isFile) return null
        return try {
            decode(cipher.decrypt(file.readBytes()))
        } catch (ignored: AEADBadTagException) {
            forget()
        } catch (ignored: KeyPermanentlyInvalidatedException) {
            forget()
        } catch (ignored: JSONException) {
            forget()
        } catch (ignored: IllegalArgumentException) {
            forget()
        }
    }

    private fun forget(): RaLogin? {
        file.delete()
        return null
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
