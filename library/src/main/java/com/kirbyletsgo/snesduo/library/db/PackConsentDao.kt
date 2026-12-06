package com.kirbyletsgo.snesduo.library.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PackConsentDao {
    @Query("SELECT * FROM pack_consent WHERE crc32 = :crc32 AND packId = :packId")
    suspend fun get(crc32: Long, packId: String): PackConsentEntity?

    @Query("SELECT * FROM pack_consent WHERE crc32 = :crc32 AND packId = :packId")
    fun observe(crc32: Long, packId: String): Flow<PackConsentEntity?>

    @Query("SELECT * FROM pack_consent WHERE crc32 = :crc32 ORDER BY packId")
    fun observeForGame(crc32: Long): Flow<List<PackConsentEntity>>

    @Upsert
    suspend fun upsert(consent: PackConsentEntity)

    @Query("DELETE FROM pack_consent WHERE crc32 = :crc32 AND packId = :packId")
    suspend fun delete(crc32: Long, packId: String)
}
