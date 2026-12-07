package com.kirbyletsgo.snesduo.settings

import com.kirbyletsgo.snesduo.library.db.PackConsentDao
import com.kirbyletsgo.snesduo.library.db.PackConsentEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** An in-memory `pack_consent` table; [failWrites] makes upserts throw like a full disk. */
class FakeConsentDao : PackConsentDao {
    val rows = MutableStateFlow<Map<Pair<Long, String>, PackConsentEntity>>(emptyMap())
    var failWrites = false

    override suspend fun get(crc32: Long, packId: String) = rows.value[crc32 to packId]

    override fun observe(crc32: Long, packId: String): Flow<PackConsentEntity?> = rows.map { it[crc32 to packId] }

    override fun observeForGame(crc32: Long): Flow<List<PackConsentEntity>> =
        rows.map { m -> m.values.filter { it.crc32 == crc32 }.sortedBy { it.packId } }

    override suspend fun upsert(consent: PackConsentEntity) {
        check(!failWrites) { "disk full" }
        rows.value = rows.value + ((consent.crc32 to consent.packId) to consent)
    }

    override suspend fun delete(crc32: Long, packId: String) {
        rows.value = rows.value - (crc32 to packId)
    }
}
