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
 * on rescans. [coverPath] / [coverState] are filled by the artwork plan (7).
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

/** Per-game overrides; a null field means "use the global setting". Kept when a game leaves the library. */
@Entity(tableName = "game_settings")
data class GameSettingsEntity(
    @PrimaryKey val crc32: Long,
    val aspect: String? = null,
    val integerScale: Boolean? = null
)
