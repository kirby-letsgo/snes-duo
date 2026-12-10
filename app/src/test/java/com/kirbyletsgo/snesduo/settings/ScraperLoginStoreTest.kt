package com.kirbyletsgo.snesduo.settings

import com.kirbyletsgo.snesduo.library.artwork.SsUser
import java.io.File
import java.security.InvalidKeyException
import java.security.ProviderException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** [TestCipher] is Plan 6's JVM AES-GCM [SecretCipher] (app/src/test/.../settings/TestCipher.kt). */
class ScraperLoginStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val cipher = TestCipher()
    private val file get() = File(tmp.root, "secrets/screenscraper.bin")

    @Test fun `a saved login comes back, encrypted on disk`() {
        ScraperLoginStore(file, cipher).save(SsUser("tester", "hunter2-secret"))
        val again = ScraperLoginStore(file, cipher)
        assertEquals("tester", again.load()!!.ssid)
        assertEquals("hunter2-secret", again.load()!!.password)
        assertEquals("tester", again.user.value!!.ssid)
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("hunter2"))
    }

    @Test fun `logging out forgets it`() {
        val store = ScraperLoginStore(file, cipher)
        store.save(SsUser("tester", "pw"))
        store.clear()
        assertNull(store.load())
        assertFalse(file.exists())
        assertNull(ScraperLoginStore(file, cipher).load())
    }

    @Test fun `a login that no longer decrypts counts as logged out and is deleted`() {
        ScraperLoginStore(file, cipher).save(SsUser("tester", "pw"))
        assertNull(ScraperLoginStore(file, TestCipher()).load())
        assertFalse(file.exists())
    }

    @Test fun `a transient Keystore error keeps the login for the next try`() {
        ScraperLoginStore(file, cipher).save(SsUser("tester", "pw"))
        var failing = true
        val flaky = object : SecretCipher {
            override fun encrypt(plain: ByteArray): ByteArray = cipher.encrypt(plain)

            override fun decrypt(sealed: ByteArray): ByteArray {
                if (failing) throw ProviderException("Keystore busy")
                return cipher.decrypt(sealed)
            }
        }
        val store = ScraperLoginStore(file, flaky)
        assertNull(store.load())
        assertTrue(file.exists())
        failing = false
        assertEquals("tester", store.load()!!.ssid)
    }

    @Test fun `an invalidated key logs out and lets the player log in again`() {
        val broken = BrokenKeyCipher()
        ScraperLoginStore(file, broken).save(SsUser("tester", "pw"))
        broken.failure = InvalidKeyException("invalidated")
        val store = ScraperLoginStore(file, broken)
        assertNull(store.load())
        assertFalse(file.exists())
        store.save(SsUser("tester", "pw2"))
        assertEquals("pw2", ScraperLoginStore(file, broken).load()!!.password)
    }

    @Test fun `nothing stored`() {
        assertNull(ScraperLoginStore(file, cipher).load())
    }
}
