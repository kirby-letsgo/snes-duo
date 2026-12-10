package com.kirbyletsgo.snesduo.settings

import android.view.KeyEvent
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.kirbyletsgo.snesduo.controls.Binding
import com.kirbyletsgo.snesduo.controls.ControlScheme
import com.kirbyletsgo.snesduo.controls.HotkeyAction
import com.kirbyletsgo.snesduo.player.AspectMode
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun TestScope.store(scope: CoroutineScope = backgroundScope): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "settings.preferences_pb") }

    @Test fun `defaults`() = runTest {
        assertEquals(GlobalSettings(), SettingsRepository(store()).current())
    }

    @Test fun `each setting persists`() = runTest {
        val repo = SettingsRepository(store())
        repo.setAspect(AspectMode.STRETCH)
        repo.setIntegerScale(true)
        repo.setFfSpeed(4)
        val scheme = ControlScheme.DEFAULT.copy(
            actions = mapOf(HotkeyAction.EXIT to Binding.Single(KeyEvent.KEYCODE_BUTTON_MODE))
        )
        repo.setControls(scheme)
        repo.setRewind(false)
        repo.setRewindBufferMb(128)
        assertEquals(
            GlobalSettings(AspectMode.STRETCH, true, 4, scheme, rewind = false, rewindBufferMb = 128),
            repo.current()
        )
    }

    @Test fun `bad stored values are sanitised`() = runTest {
        val store = store()
        store.edit {
            it[stringPreferencesKey("aspect")] = "WIDE"
            it[intPreferencesKey("ff_speed")] = 9
            it[stringPreferencesKey("controls")] = "garbage"
            it[intPreferencesKey("rewind_buffer_mb")] = 100
        }
        val settings = SettingsRepository(store).current()
        assertEquals(AspectMode.FOUR_THREE, settings.aspect)
        assertEquals(4, settings.ffSpeed)
        assertEquals(ControlScheme.DEFAULT, settings.controls)
        assertEquals(64, settings.rewindBufferMb)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `fast-forward speed outside 2 to 4 is rejected`() = runTest {
        SettingsRepository(store()).setFfSpeed(5)
    }

    @Test fun `a corrupt settings file falls back to defaults`() = runTest {
        val file = File(tmp.root, "bad.preferences_pb")
        file.writeBytes(byteArrayOf(0x0A, 0x7F, 0x13, 0x37, 0x42, 0x42, 0x42))
        val repo = SettingsRepository(SettingsRepository.createStore(backgroundScope) { file })
        assertEquals(GlobalSettings(), repo.current())
        repo.setFfSpeed(3)
        assertEquals(3, repo.current().ffSpeed)
    }

    @Test fun `rewind is on with 64 MB by default`() = runTest {
        val settings = SettingsRepository(store()).current()
        assertEquals(true, settings.rewind)
        assertEquals(64, settings.rewindBufferMb)
        assertEquals(64, settings.rewindBudgetMb)
    }

    @Test fun `rewind off means no budget`() {
        assertEquals(0, GlobalSettings(rewind = false, rewindBufferMb = 128).rewindBudgetMb)
        assertEquals(128, GlobalSettings(rewindBufferMb = 128).rewindBudgetMb)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rewind buffer outside 32, 64, 128 MB is rejected`() = runTest {
        SettingsRepository(store()).setRewindBufferMb(100)
    }

    @Test fun `the cover offer is remembered once shown`() = runTest {
        val repo = SettingsRepository(store())
        assertEquals(false, repo.current().coverOfferShown)
        repo.setCoverOfferShown()
        assertEquals(true, repo.current().coverOfferShown)
    }

    @Test fun `packs can change games is off by default and persists`() = runTest {
        val repo = SettingsRepository(store())
        assertEquals(false, repo.current().packsCanWrite)
        repo.setPacksCanWrite(true)
        assertEquals(true, repo.current().packsCanWrite)
    }

    @Test fun `the artwork folder is kept and cleared`() = runTest {
        val repo = SettingsRepository(store())
        repo.setArtworkFolder("content://tree/art", "thumbnails")
        assertEquals("content://tree/art", repo.current().artworkFolder)
        assertEquals("thumbnails", repo.current().artworkFolderName)
        repo.setArtworkFolder(null, null)
        assertEquals(null, repo.current().artworkFolder)
        assertEquals(null, repo.current().artworkFolderName)
    }
}
