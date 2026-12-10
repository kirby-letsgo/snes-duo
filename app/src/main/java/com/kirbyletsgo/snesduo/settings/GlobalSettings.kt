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
    val controls: ControlScheme = ControlScheme.DEFAULT,
    val rewind: Boolean = true,
    val rewindBufferMb: Int = DEFAULT_REWIND_BUFFER_MB,
    /** "Packs can change games": packs that ask may change game memory once the player allows them (default off). */
    val packsCanWrite: Boolean = false,
    /** The artwork folder (a SAF tree URI with a persisted read grant) and its name, or null (Plan 7). */
    val artworkFolder: String? = null,
    val artworkFolderName: String? = null,
    /** The library already offered to find cover art once (after the first scan that added games). */
    val coverOfferShown: Boolean = false
) {
    /** The rewind memory budget a game starts with: 0 when rewind is off. */
    val rewindBudgetMb: Int get() = if (rewind) rewindBufferMb else 0

    companion object {
        const val DEFAULT_FF_SPEED = 2
        val FF_SPEEDS = 2..4
        const val DEFAULT_REWIND_BUFFER_MB = 64
        val REWIND_BUFFER_SIZES_MB = listOf(32, 64, 128)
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

    suspend fun setPacksCanWrite(on: Boolean) {
        store.edit { it[PACKS_CAN_WRITE] = on }
    }

    suspend fun setRewind(on: Boolean) {
        store.edit { it[REWIND] = on }
    }

    suspend fun setRewindBufferMb(mb: Int) {
        require(mb in GlobalSettings.REWIND_BUFFER_SIZES_MB) { "Rewind buffer must be 32, 64 or 128 MB, was $mb" }
        store.edit { it[REWIND_BUFFER_MB] = mb }
    }

    suspend fun setArtworkFolder(uri: String?, name: String?) {
        store.edit {
            if (uri == null) {
                it.remove(ARTWORK_FOLDER)
                it.remove(ARTWORK_FOLDER_NAME)
            } else {
                it[ARTWORK_FOLDER] = uri
                it[ARTWORK_FOLDER_NAME] = name ?: uri
            }
        }
    }

    suspend fun setCoverOfferShown() {
        store.edit { it[COVER_OFFER_SHOWN] = true }
    }

    private fun read(p: Preferences) = GlobalSettings(
        aspect = AspectMode.fromName(p[ASPECT]) ?: AspectMode.FOUR_THREE,
        integerScale = p[INTEGER_SCALE] ?: false,
        ffSpeed = (p[FF_SPEED] ?: GlobalSettings.DEFAULT_FF_SPEED).coerceIn(GlobalSettings.FF_SPEEDS),
        controls = ControlSchemeCodec.decode(p[CONTROLS]),
        rewind = p[REWIND] ?: true,
        rewindBufferMb = p[REWIND_BUFFER_MB]?.takeIf { it in GlobalSettings.REWIND_BUFFER_SIZES_MB }
            ?: GlobalSettings.DEFAULT_REWIND_BUFFER_MB,
        packsCanWrite = p[PACKS_CAN_WRITE] ?: false,
        artworkFolder = p[ARTWORK_FOLDER],
        artworkFolderName = p[ARTWORK_FOLDER_NAME],
        coverOfferShown = p[COVER_OFFER_SHOWN] ?: false
    )

    companion object {
        private val ASPECT = stringPreferencesKey("aspect")
        private val INTEGER_SCALE = booleanPreferencesKey("integer_scale")
        private val FF_SPEED = intPreferencesKey("ff_speed")
        private val CONTROLS = stringPreferencesKey("controls")
        private val REWIND = booleanPreferencesKey("rewind")
        private val REWIND_BUFFER_MB = intPreferencesKey("rewind_buffer_mb")
        private val PACKS_CAN_WRITE = booleanPreferencesKey("packs_can_write")
        private val ARTWORK_FOLDER = stringPreferencesKey("artwork_folder")
        private val ARTWORK_FOLDER_NAME = stringPreferencesKey("artwork_folder_name")
        private val COVER_OFFER_SHOWN = booleanPreferencesKey("cover_offer_shown")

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
