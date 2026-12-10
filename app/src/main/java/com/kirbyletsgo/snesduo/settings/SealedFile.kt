package com.kirbyletsgo.snesduo.settings

import com.kirbyletsgo.snesduo.saves.AtomicFiles
import java.io.File
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import org.json.JSONException

/**
 * One secret kept in [file], encrypted with [cipher]. Failures are either transient (the Keystore is busy: thrown,
 * the file stays for the next try) or permanent: contents that can never decrypt drop the file, and a key that is
 * broken for good ([SecretCipher.isKeyBroken]) is also deleted so the next save makes a fresh one and the player can
 * log in again. Blocking IO: call off the main thread.
 */
class SealedFile(private val file: File, private val cipher: SecretCipher) {
    /**
     * The decoded secret; null when there is none or it can never be decrypted (then it's forgotten). Throws
     * GeneralSecurityException, ProviderException or IOException on transient failures.
     */
    fun <T> read(decode: (ByteArray) -> T): T? {
        if (!file.isFile) return null
        return try {
            decode(cipher.decrypt(file.readBytes()))
        } catch (e: GeneralSecurityException) {
            forgetIfPermanent(e)
        } catch (e: ProviderException) {
            forgetIfPermanent(e)
        } catch (ignored: JSONException) {
            forget()
        } catch (ignored: IllegalArgumentException) {
            forget()
        }
    }

    /** Encrypts and stores [plain]; a permanently broken key is replaced by a fresh one and the write retried once. */
    fun write(plain: ByteArray) {
        file.parentFile?.mkdirs()
        val sealed = try {
            cipher.encrypt(plain)
        } catch (e: GeneralSecurityException) {
            retryWithFreshKey(e, plain)
        } catch (e: ProviderException) {
            retryWithFreshKey(e, plain)
        }
        AtomicFiles.write(file, sealed)
    }

    fun delete() {
        file.delete()
    }

    private fun <T> forgetIfPermanent(e: Exception): T? {
        when {
            SecretCipher.isKeyBroken(e) -> cipher.reset()
            e !is AEADBadTagException -> throw e
        }
        return forget()
    }

    private fun retryWithFreshKey(e: Exception, plain: ByteArray): ByteArray {
        if (!SecretCipher.isKeyBroken(e)) throw e
        cipher.reset()
        file.delete() // sealed with the old key: unreadable from now on
        return cipher.encrypt(plain)
    }

    private fun <T> forget(): T? {
        file.delete()
        return null
    }
}
