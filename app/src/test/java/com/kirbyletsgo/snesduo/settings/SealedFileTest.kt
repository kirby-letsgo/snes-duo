package com.kirbyletsgo.snesduo.settings

import java.io.File
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A Keystore key that fails with [failure] until [reset] replaces it. */
class BrokenKeyCipher(var failure: Exception? = null) : SecretCipher {
    private var key = TestCipher()
    var resets = 0

    override fun encrypt(plain: ByteArray): ByteArray = failure?.let { throw it } ?: key.encrypt(plain)

    override fun decrypt(sealed: ByteArray): ByteArray = failure?.let { throw it } ?: key.decrypt(sealed)

    override fun reset() {
        resets++
        failure = null
        key = TestCipher()
    }
}

class SealedFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file get() = File(tmp.root, "secrets/s.bin")

    @Test fun `an unrecoverable key drops the key and the file`() {
        val cipher = BrokenKeyCipher()
        SealedFile(file, cipher).write(byteArrayOf(1))
        cipher.failure = UnrecoverableKeyException("gone")
        assertNull(SealedFile(file, cipher).read { it })
        assertFalse(file.exists())
        assertEquals(1, cipher.resets)
        SealedFile(file, cipher).write(byteArrayOf(2))
        assertArrayEquals(byteArrayOf(2), SealedFile(file, cipher).read { it })
    }

    @Test fun `a save with a broken key makes a fresh key and succeeds`() {
        val failures = listOf(InvalidKeyException("x"), KeyStoreException("corrupt"), ProviderException(KeyStoreException()))
        for (failure in failures) {
            val cipher = BrokenKeyCipher(failure)
            SealedFile(file, cipher).write(byteArrayOf(3))
            assertEquals(1, cipher.resets)
            assertArrayEquals(byteArrayOf(3), SealedFile(file, cipher).read { it })
        }
    }

    @Test fun `a transient failure keeps the key and the file`() {
        val cipher = BrokenKeyCipher()
        SealedFile(file, cipher).write(byteArrayOf(1))
        cipher.failure = ProviderException("Keystore busy")
        assertThrows(ProviderException::class.java) { SealedFile(file, cipher).read { it } }
        assertThrows(ProviderException::class.java) { SealedFile(file, cipher).write(byteArrayOf(2)) }
        assertTrue(file.exists())
        assertEquals(0, cipher.resets)
    }

    @Test fun `contents another key sealed are dropped but the key is kept`() {
        SealedFile(file, TestCipher()).write(byteArrayOf(1))
        val cipher = BrokenKeyCipher()
        assertNull(SealedFile(file, cipher).read { it })
        assertFalse(file.exists())
        assertEquals(0, cipher.resets)
    }
}
