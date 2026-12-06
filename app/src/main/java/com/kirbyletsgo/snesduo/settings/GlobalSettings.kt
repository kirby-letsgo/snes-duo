package com.kirbyletsgo.snesduo.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.kirbyletsgo.snesduo.controls.ControlScheme
import com.kirbyletsgo.snesduo.controls.ControlSchemeCodec
import com.kirbyletsgo.snesduo.player.AspectMode
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** App-wide settings. Per-game video overrides live in Room (`GameSettingsStore`). */
data class GlobalSettings(
    val aspect: AspectMode = AspectMode.FOUR_THREE,
    val integerScale: Boolean = false,
    val ffSpeed: Int = DEFAULT_FF_SPEED,
    val controls: ControlScheme = ControlScheme.DEFAULT
) {
    companion object {
        const val DEFAULT_FF_SPEED = 2
        val FF_SPEEDS = 2..4
    }
}

/** Global settings in Preferences DataStore (file `settings.preferences_pb`). One instance per process. */
class SettingsRepository(private val store: DataStore<Preferences>) {
    val settings: Flow<GlobalSettings> = store.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map(::read)

    suspend fun current(): GlobalSettings = settings.first()

    suspend fun setAspect(mode: AspectMode) {
        store.edit { it[ASPECT] = mode.name }
    }

    suspend fun setIntegerScale(on: Boolean) {
        store.edit { it[INTEGER_SCALE] = on }
    }

    suspend fun setFfSpeed(speed: Int) {
        require(speed in GlobalSettings.FF_SPEEDS) { "Fast-forward speed must be 2..4, was $speed" }
        store.edit { it[FF_SPEED] = speed }
    }

    suspend fun setControls(scheme: ControlScheme) {
        store.edit { it[CONTROLS] = ControlSchemeCodec.encode(scheme) }
    }

    private fun read(p: Preferences) = GlobalSettings(
        aspect = AspectMode.fromName(p[ASPECT]) ?: AspectMode.FOUR_THREE,
        integerScale = p[INTEGER_SCALE] ?: false,
        ffSpeed = (p[FF_SPEED] ?: GlobalSettings.DEFAULT_FF_SPEED).coerceIn(GlobalSettings.FF_SPEEDS),
        controls = ControlSchemeCodec.decode(p[CONTROLS])
    )

    companion object {
        private val ASPECT = stringPreferencesKey("aspect")
        private val INTEGER_SCALE = booleanPreferencesKey("integer_scale")
        private val FF_SPEED = intPreferencesKey("ff_speed")
        private val CONTROLS = stringPreferencesKey("controls")

        /** A corrupt settings file is replaced by defaults instead of crashing every read. */
        fun createStore(scope: CoroutineScope, produceFile: () -> File): DataStore<Preferences> =
            PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = produceFile
            )

        fun create(context: Context): SettingsRepository = SettingsRepository(
            createStore(CoroutineScope(Dispatchers.IO + SupervisorJob())) {
                context.applicationContext.preferencesDataStoreFile("settings")
            }
        )
    }
}
