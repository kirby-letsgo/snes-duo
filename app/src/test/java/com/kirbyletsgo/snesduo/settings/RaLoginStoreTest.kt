package com.kirbyletsgo.snesduo.settings

import java.io.File
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RaLoginStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val cipher = TestCipher()
    private val file get() = File(tmp.root, "secrets/retroachievements.bin")

    @Test fun `a saved login comes back, encrypted on disk`() {
        RaLoginStore(file, cipher).save(RaLogin("tester", "tok-5ecret"))
        val again = RaLoginStore(file, cipher)
        assertEquals(RaLogin("tester", "tok-5ecret"), again.load())
        val disk = String(file.readBytes(), Charsets.ISO_8859_1)
        assertFalse(disk.contains("tok-5ecret"))
        assertFalse(disk.contains("tester"))
    }

    @Test fun `logging out forgets it`() {
        val store = RaLoginStore(file, cipher)
        store.save(RaLogin("tester", "t"))
        store.clear()
        assertNull(store.load())
        assertFalse(file.exists())
        assertNull(RaLoginStore(file, cipher).load())
    }

    @Test fun `a login that no longer decrypts counts as logged out and is deleted`() {
        RaLoginStore(file, cipher).save(RaLogin("tester", "t"))
        assertNull(RaLoginStore(file, TestCipher()).load())
        assertFalse(file.exists())
    }

    @Test fun `a transient Keystore error keeps the login for the next try`() {
        RaLoginStore(file, cipher).save(RaLogin("tester", "t"))
        var failing = true
        val flaky = object : SecretCipher {
            override fun encrypt(plain: ByteArray): ByteArray = cipher.encrypt(plain)

            override fun decrypt(sealed: ByteArray): ByteArray {
                if (failing) throw ProviderException("Keystore busy")
                return cipher.decrypt(sealed)
            }
        }
        val store = RaLoginStore(file, flaky)
        assertNull(store.load())
        assertTrue(file.exists())
        failing = false
        assertEquals("tester", store.load()!!.user)
    }

    @Test fun `an unrecoverable key logs out and lets the player log in again`() {
        val broken = BrokenKeyCipher()
        RaLoginStore(file, broken).save(RaLogin("tester", "t"))
        broken.failure = UnrecoverableKeyException("key gone")
        val store = RaLoginStore(file, broken)
        assertNull(store.load())
        assertFalse(file.exists())
        store.save(RaLogin("tester", "t2"))
        assertEquals("t2", RaLoginStore(file, broken).load()!!.token)
    }

    @Test fun `nothing stored`() {
        assertNull(RaLoginStore(file, cipher).load())
    }

    @Test fun `the token never reaches a log line`() {
        assertFalse(RaLogin("tester", "tok-5ecret").toString().contains("tok-5ecret"))
    }
}
