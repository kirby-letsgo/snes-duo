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
        assertEquals(GlobalSettings(AspectMode.STRETCH, true, 4, scheme), repo.current())
    }

    @Test fun `bad stored values are sanitised`() = runTest {
        val store = store()
        store.edit {
            it[stringPreferencesKey("aspect")] = "WIDE"
            it[intPreferencesKey("ff_speed")] = 9
            it[stringPreferencesKey("controls")] = "garbage"
        }
        val settings = SettingsRepository(store).current()
        assertEquals(AspectMode.FOUR_THREE, settings.aspect)
        assertEquals(4, settings.ffSpeed)
        assertEquals(ControlScheme.DEFAULT, settings.controls)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `fast-forward speed outside 2 to 4 is rejected`() = runTest {
        SettingsRepository(store()).setFfSpeed(5)
    }
}
