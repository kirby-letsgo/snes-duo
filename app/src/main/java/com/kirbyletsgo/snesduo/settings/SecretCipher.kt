package com.kirbyletsgo.snesduo.settings

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts small secrets. The app uses [KeystoreCipher]; tests a plain AES-GCM key. */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray

    fun decrypt(sealed: ByteArray): ByteArray

    /** Deletes the key, so the next [encrypt] makes a fresh one. Called once the key is [isKeyBroken]. */
    fun reset() {}

    companion object {
        /**
         * Whether [e] (or a cause) says the key itself is unusable for good: unrecoverable, invalidated or rejected,
         * or a Keystore entry error that the Keystore doesn't call transient. Anything else may pass.
         */
        fun isKeyBroken(e: Throwable): Boolean {
            val chain = generateSequence(e) { it.cause }.take(MAX_CAUSES).toList()
            if (chain.any(::isTransientKeystoreFailure)) return false
            return chain.any {
                it is UnrecoverableKeyException || it is InvalidKeyException || it is KeyStoreException
            }
        }

        /** Android 13+ says which Keystore errors pass ([android.security.KeyStoreException.isTransientFailure]). */
        private fun isTransientKeystoreFailure(e: Throwable): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                e is android.security.KeyStoreException &&
                e.isTransientFailure

        private const val MAX_CAUSES = 8
    }
}

/**
 * AES-256-GCM with a key that lives in the Android Keystore and never leaves it; a fresh random IV per encryption
 * (the Keystore picks it). Output: 12-byte IV, then ciphertext and tag. Throws GeneralSecurityException (or the
 * Keystore's ProviderException) when the key is gone. Used for the RetroAchievements token (Plan 6) and the
 * ScreenScraper login (Plan 7), each under its own alias.
 */
class KeystoreCipher(private val alias: String) : SecretCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        require(sealed.size > IV_BYTES) { "Too short to be encrypted" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    override fun reset() {
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(alias)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_BITS)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
        const val KEY_BITS = 256
    }
}
