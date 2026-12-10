package com.kirbyletsgo.snesduo.library.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A ROM folder the user added (a SAF tree URI with a persisted read permission). */
@Entity(tableName = "rom_folder")
data class RomFolderEntity(@PrimaryKey val uri: String, val name: String, val addedAt: Long)

/**
 * One playable game, keyed by the headerless CRC32 of its ROM. [title] is the file name without extension; the
 * header fields come from `SnesHeader`. [sizeBytes] and [lastModified] are the file's, used to skip unchanged files
 * on rescans. [coverPath] is the cached cover (Plan 7) and [coverState] one of [CoverState].
 */
@Entity(tableName = "game", indices = [Index("folderUri"), Index("fileUri")])
data class GameEntity(
    @PrimaryKey val crc32: Long,
    val title: String,
    val headerTitle: String,
    val country: String,
    val video: String,
    val mapMode: String,
    val chip: String?,
    val sramBytes: Int,
    val battery: Boolean,
    val fileUri: String,
    val fileName: String,
    val folderUri: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val coverPath: String? = null,
    val coverState: Int = 0
)

/** A file in a ROM folder that couldn't be used, with the reason shown to the player. */
@Entity(tableName = "scan_error", indices = [Index("folderUri")])
data class ScanErrorEntity(
    @PrimaryKey val fileUri: String,
    val fileName: String,
    val folderUri: String,
    val message: String,
    val sizeBytes: Long,
    val lastModified: Long
)

/**
 * Per-game overrides; a null field means "use the global setting". Kept when a game leaves the library.
 * [packId]: the companion pack — null = automatic (the first installed pack made for this ROM), "" = none.
 */
@Entity(tableName = "game_settings")
data class GameSettingsEntity(
    @PrimaryKey val crc32: Long,
    val aspect: String? = null,
    val integerScale: Boolean? = null,
    val packId: String? = null
)

/**
 * The player's answer to "may this pack change this game?" (one per game and pack). [fingerprint] identifies the
 * pack's files the answer was given for: when the installed pack's files differ (an update, a re-import), the
 * answer no longer applies and the player is asked again ([appliesTo]).
 */
@Entity(tableName = "pack_consent", primaryKeys = ["crc32", "packId"])
data class PackConsentEntity(
    val crc32: Long,
    val packId: String,
    val fingerprint: String,
    val allowed: Boolean,
    val decidedAt: Long
) {
    fun appliesTo(currentFingerprint: String): Boolean = fingerprint == currentFingerprint
}

/**
 * The [GameEntity] columns a scan owns: everything but the cover. A rescan updates a row through this, so a cover
 * changed while the scan ran (scraped, picked, removed) is never put back to what the scan read.
 */
data class GameScanFields(
    val crc32: Long,
    val title: String,
    val headerTitle: String,
    val country: String,
    val video: String,
    val mapMode: String,
    val chip: String?,
    val sramBytes: Int,
    val battery: Boolean,
    val fileUri: String,
    val fileName: String,
    val folderUri: String,
    val sizeBytes: Long,
    val lastModified: Long
) {
    companion object {
        fun of(game: GameEntity) = with(game) {
            GameScanFields(
                crc32, title, headerTitle, country, video, mapMode, chip, sramBytes, battery, fileUri, fileName,
                folderUri, sizeBytes, lastModified
            )
        }
    }
}
