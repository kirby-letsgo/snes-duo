package com.kirbyletsgo.snesduo.settings

import com.kirbyletsgo.snesduo.library.db.PackConsentDao
import com.kirbyletsgo.snesduo.library.db.PackConsentEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The player's answers to "may this pack change this game?" (Room `pack_consent`). An answer belongs to the pack's
 * files it was given for (their fingerprint, `PreparedPack.Ready.fingerprint`): once those change, it no longer
 * applies and the player is asked again.
 */
class ConsentStore(private val dao: PackConsentDao, private val clock: () -> Long = System::currentTimeMillis) {
    /**
     * true / false, or null when the player hasn't answered for these pack files. A null [fingerprint] (the pack's
     * files couldn't be read) matches no stored answer.
     */
    fun observe(crc32: Long, packId: String, fingerprint: String?): Flow<Boolean?> {
        if (fingerprint == null) return flowOf(null)
        return dao.observe(crc32, packId).map { row -> row?.takeIf { it.appliesTo(fingerprint) }?.allowed }
            .distinctUntilChanged()
    }

    /** The stored row for this pack and game, whatever pack files it was given for. */
    fun observeRow(crc32: Long, packId: String): Flow<PackConsentEntity?> = dao.observe(crc32, packId)

    fun observeForGame(crc32: Long): Flow<List<PackConsentEntity>> = dao.observeForGame(crc32)

    /** Stores the answer for the pack files [fingerprint] identifies (replacing any earlier answer). */
    suspend fun answer(crc32: Long, packId: String, fingerprint: String, allowed: Boolean) =
        dao.upsert(PackConsentEntity(crc32, packId, fingerprint, allowed, clock()))

    /** Revokes the answer: the player is asked again the next time the pack tries to change the game. */
    suspend fun forget(crc32: Long, packId: String) = dao.delete(crc32, packId)

    companion object {
        /** Whether [row] counts for the pack files [fingerprint] identifies (null: unknown, so it doesn't). */
        fun stillApplies(row: PackConsentEntity, fingerprint: String?): Boolean =
            fingerprint != null && row.appliesTo(fingerprint)
    }
}
