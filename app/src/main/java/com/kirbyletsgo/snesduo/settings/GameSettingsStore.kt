package com.kirbyletsgo.snesduo.settings

import com.kirbyletsgo.snesduo.library.db.GameSettingsDao
import com.kirbyletsgo.snesduo.library.db.GameSettingsEntity
import com.kirbyletsgo.snesduo.player.AspectMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How a game is drawn: its own overrides on top of the global settings. */
data class VideoSettings(val aspect: AspectMode, val integerScale: Boolean) {
    companion object {
        fun resolve(global: GlobalSettings, game: GameSettingsEntity?): VideoSettings = VideoSettings(
            aspect = AspectMode.fromName(game?.aspect) ?: global.aspect,
            integerScale = game?.integerScale ?: global.integerScale
        )
    }
}

/** Per-game overrides (Room `game_settings`). A null value means "use the global setting". */
class GameSettingsStore(private val dao: GameSettingsDao) {
    private val lock = Mutex()

    suspend fun get(crc32: Long): GameSettingsEntity? = dao.get(crc32)

    fun observe(crc32: Long): Flow<GameSettingsEntity?> = dao.observe(crc32)

    suspend fun setAspect(crc32: Long, aspect: AspectMode?) = update(crc32) { it.copy(aspect = aspect?.name) }

    suspend fun setIntegerScale(crc32: Long, on: Boolean?) = update(crc32) { it.copy(integerScale = on) }

    /** The game's companion pack: null = automatic, "" = none, else a pack id. */
    suspend fun setPackId(crc32: Long, packId: String?) = update(crc32) { it.copy(packId = packId) }

    /** Read-modify-write under a lock so two quick changes to different fields can't overwrite each other. */
    private suspend fun update(crc32: Long, change: (GameSettingsEntity) -> GameSettingsEntity) = lock.withLock {
        dao.upsert(change(dao.get(crc32) ?: GameSettingsEntity(crc32)))
    }
}
