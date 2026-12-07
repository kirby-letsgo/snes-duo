package com.kirbyletsgo.snesduo.player.companion

import android.util.Log
import com.kirbyletsgo.snesduo.companion.runtime.WriteDecision
import com.kirbyletsgo.snesduo.companion.runtime.WritePolicy
import com.kirbyletsgo.snesduo.settings.ConsentStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf

/**
 * The running pack copy that wants to change game [crc32]: its id, the copy's fingerprint
 * (`PreparedPack.Ready.fingerprint`, null when unreadable) and whether the copy's manifest asks for `memory-write`.
 */
data class WriteTarget(val crc32: Long, val packId: String, val fingerprint: String?, val canWrite: Boolean)

/**
 * Whether [target] may change its game, live: the manifest's permission, the "Packs can change games" setting
 * ([settingOn]), the player's stored answer for these pack files ([consents]) and RetroAchievements hardcore
 * ([hardcore]), combined by [WritePolicy].
 *
 * An answer is stored keyed by the copy's fingerprint, so it no longer applies once the pack's files change. When it
 * can't be stored (no fingerprint, or the write failed) it is kept here, for this game only, until the player
 * revokes this pack's stored row in Game settings (the row disappears).
 */
class PackWriteAccess(
    private val target: WriteTarget,
    private val settingOn: Flow<Boolean>,
    private val consents: ConsentStore,
    private val hardcore: Flow<Boolean>
) {
    private val local = MutableStateFlow<Boolean?>(null)

    /** A stored row for this pack and game was seen; its disappearing means the player revoked it. */
    private var hadRow = false

    /**
     * The live decision. Collect it once per instance ([CompanionSession] does): [hadRow] is state kept inside the
     * `combine` transform and shared by every collection, so a second, concurrent collector would see the other's row
     * history and could miss or invent a revoke.
     */
    val decisions: Flow<WriteDecision> = if (!target.canWrite) {
        flowOf(WriteDecision.Denied(WritePolicy.NO_PERMISSION))
    } else {
        combine(settingOn, consents.observeRow(target.crc32, target.packId), local, hardcore) { on, row, here, hc ->
            val revoked = row == null && hadRow
            hadRow = row != null
            if (revoked) local.value = null
            val stored = row?.takeIf { ConsentStore.stillApplies(it, target.fingerprint) }?.allowed
            val mine = if (revoked) null else here
            WritePolicy.decide(canWrite = true, settingOn = on, consent = mine ?: stored, hardcore = hc)
        }.distinctUntilChanged()
    }

    /** The player answered. Never throws: an answer that can't be stored still counts for this game. */
    suspend fun answer(allowed: Boolean) {
        val fingerprint = target.fingerprint
        if (fingerprint == null) {
            local.value = allowed
            return
        }
        runCatching { consents.answer(target.crc32, target.packId, fingerprint, allowed) }.onFailure {
            Log.w(TAG, "Couldn't store the answer; it counts until the game ends", it)
            local.value = allowed
        }
    }

    private companion object {
        const val TAG = "PackWriteAccess"
    }
}
