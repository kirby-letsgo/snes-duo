package com.kirbyletsgo.snesduo.settings

import com.kirbyletsgo.snesduo.library.artwork.SsUser
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * The player's optional ScreenScraper login (Settings › Cover art). ScreenScraper has no tokens (every request
 * carries the password), so the password itself is kept, encrypted with [cipher], in [file]. That's in no-backup
 * storage: the Keystore key wouldn't survive a restore anyway. The file is deleted only when it can never be
 * decrypted (wrong, invalidated or unrecoverable key, corrupt contents; a broken key is replaced, see [SealedFile]);
 * a transient Keystore error leaves it for the next try. Blocking IO: call off the main thread.
 */
class ScraperLoginStore(file: File, cipher: SecretCipher) {
    private val sealed = SealedFile(file, cipher)
    private val lock = Any()
    private var loaded = false
    private val state = MutableStateFlow<SsUser?>(null)

    /** The login once [load] has run; null before that and when logged out. */
    val user: StateFlow<SsUser?> = state

    fun load(): SsUser? = synchronized(lock) {
        if (!loaded) {
            try {
                state.value = sealed.read(::decode)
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
        val json = JSONObject().put(SSID, user.ssid).put(PASSWORD, user.password).toString()
        sealed.write(json.toByteArray(Charsets.UTF_8))
        state.value = user
        loaded = true
    }

    fun clear() = synchronized(lock) {
        sealed.delete()
        state.value = null
        loaded = true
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
