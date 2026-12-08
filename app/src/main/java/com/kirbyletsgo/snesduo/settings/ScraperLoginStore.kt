package com.kirbyletsgo.snesduo.settings

import android.security.keystore.KeyPermanentlyInvalidatedException
import com.kirbyletsgo.snesduo.library.artwork.SsUser
import com.kirbyletsgo.snesduo.saves.AtomicFiles
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONException
import org.json.JSONObject

/**
 * The player's optional ScreenScraper login (Settings › Cover art). ScreenScraper has no tokens (every request
 * carries the password), so the password itself is kept, encrypted with [cipher], in [file]. That's in no-backup
 * storage: the Keystore key wouldn't survive a restore anyway. The file is deleted only when it can never be
 * decrypted (wrong or invalidated key, corrupt contents); a transient Keystore error leaves it for the next try.
 * Blocking IO: call off the main thread.
 */
class ScraperLoginStore(private val file: File, private val cipher: SecretCipher) {
    private val lock = Any()
    private var loaded = false
    private val state = MutableStateFlow<SsUser?>(null)

    /** The login once [load] has run; null before that and when logged out. */
    val user: StateFlow<SsUser?> = state

    fun load(): SsUser? = synchronized(lock) {
        if (!loaded) {
            try {
                state.value = read()
                loaded = true
            } catch (ignored: ProviderException) {
                // The Keystore failed for now: keep the file, try again on the next load.
            } catch (ignored: GeneralSecurityException) {
                // Likewise.
            } catch (ignored: IOException) {
                // Likewise.
            }
        }
        state.value
    }

    fun save(user: SsUser) = synchronized(lock) {
        file.parentFile?.mkdirs()
        val json = JSONObject().put(SSID, user.ssid).put(PASSWORD, user.password).toString()
        AtomicFiles.write(file, cipher.encrypt(json.toByteArray(Charsets.UTF_8)))
        state.value = user
        loaded = true
    }

    fun clear() = synchronized(lock) {
        file.delete()
        state.value = null
        loaded = true
    }

    /** Lets transient errors through; forgets the login only when the file can never be decrypted. */
    private fun read(): SsUser? {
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

    private fun forget(): SsUser? {
        file.delete()
        return null
    }

    private fun decode(bytes: ByteArray): SsUser {
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        return SsUser(json.getString(SSID), json.getString(PASSWORD))
    }

    private companion object {
        const val SSID = "ssid"
        const val PASSWORD = "sspassword"
    }
}
