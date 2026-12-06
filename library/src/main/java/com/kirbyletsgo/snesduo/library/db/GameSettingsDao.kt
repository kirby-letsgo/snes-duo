package com.kirbyletsgo.snesduo.library.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface GameSettingsDao {
    @Query("SELECT * FROM game_settings WHERE crc32 = :crc32")
    suspend fun get(crc32: Long): GameSettingsEntity?

    @Query("SELECT * FROM game_settings WHERE crc32 = :crc32")
    fun observe(crc32: Long): Flow<GameSettingsEntity?>

    @Upsert
    suspend fun upsert(settings: GameSettingsEntity)
}
