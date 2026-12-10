package com.kirbyletsgo.snesduo.library.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
abstract class LibraryDao {
    // Folders

    @Query("SELECT * FROM rom_folder ORDER BY name COLLATE NOCASE")
    abstract fun observeFolders(): Flow<List<RomFolderEntity>>

    @Query("SELECT * FROM rom_folder")
    abstract suspend fun folders(): List<RomFolderEntity>

    @Upsert
    abstract suspend fun upsertFolder(folder: RomFolderEntity)

    @Query("DELETE FROM rom_folder WHERE uri = :uri")
    abstract suspend fun deleteFolderRow(uri: String)

    @Query("DELETE FROM game WHERE folderUri = :folderUri")
    abstract suspend fun deleteGamesInFolder(folderUri: String)

    @Query("DELETE FROM scan_error WHERE folderUri = :folderUri")
    abstract suspend fun deleteErrorsInFolder(folderUri: String)

    /** Forgets a folder and everything found in it. Never touches the files, saves or per-game settings. */
    @Transaction
    open suspend fun removeFolder(uri: String) {
        deleteFolderRow(uri)
        deleteGamesInFolder(uri)
        deleteErrorsInFolder(uri)
    }

    // Games

    @Query("SELECT * FROM game ORDER BY title COLLATE NOCASE")
    abstract fun observeGames(): Flow<List<GameEntity>>

    @Query("SELECT * FROM game WHERE folderUri = :folderUri")
    abstract suspend fun gamesInFolder(folderUri: String): List<GameEntity>

    @Query("SELECT * FROM game WHERE crc32 = :crc32")
    abstract suspend fun game(crc32: Long): GameEntity?

    @Upsert
    abstract suspend fun upsertGame(game: GameEntity)

    @Query("DELETE FROM game WHERE fileUri = :fileUri")
    abstract suspend fun deleteGameByFile(fileUri: String)

    @Query("DELETE FROM game WHERE crc32 IN (:crcs)")
    protected abstract suspend fun deleteGamesChunk(crcs: List<Long>)

    @Query("DELETE FROM game WHERE fileUri IN (:uris)")
    protected abstract suspend fun deleteGameFilesChunk(uris: List<String>)

    suspend fun deleteGames(crcs: List<Long>) = crcs.chunked(IN_CHUNK).forEach { deleteGamesChunk(it) }

    /** Deletes the games read from these files (by file, so a rename that kept the CRC isn't undone). */
    suspend fun deleteGameFiles(uris: List<String>) = uris.chunked(IN_CHUNK).forEach { deleteGameFilesChunk(it) }

    // Covers

    @Query("SELECT * FROM game WHERE crc32 = :crc32")
    abstract fun observeGame(crc32: Long): Flow<GameEntity?>

    /** The games Scrape library looks at: no cover yet, or not on ScreenScraper (artwork folder only). */
    @Query(
        "SELECT * FROM game WHERE coverState IN (${CoverState.NONE}, ${CoverState.NOT_FOUND}) " +
            "ORDER BY title COLLATE NOCASE"
    )
    abstract suspend fun gamesToScrape(): List<GameEntity>

    @Query("UPDATE game SET coverPath = :path, coverState = :state WHERE crc32 = :crc32")
    abstract suspend fun setCover(crc32: Long, path: String?, state: Int)

    /**
     * Scrape library's write: only while the game still waits for a cover (NONE or NOT_FOUND), so a Remove or a
     * cover picked on the Cover page during a run is never overwritten. Returns the rows changed (0 or 1).
     */
    @Query(
        "UPDATE game SET coverPath = :path, coverState = :state WHERE crc32 = :crc32 " +
            "AND coverState IN (${CoverState.NONE}, ${CoverState.NOT_FOUND})"
    )
    abstract suspend fun setCoverIfWaiting(crc32: Long, path: String?, state: Int): Int

    // Scan errors

    @Query("SELECT * FROM scan_error ORDER BY fileName COLLATE NOCASE")
    abstract fun observeErrors(): Flow<List<ScanErrorEntity>>

    @Query("SELECT * FROM scan_error WHERE folderUri = :folderUri")
    abstract suspend fun errorsInFolder(folderUri: String): List<ScanErrorEntity>

    @Upsert
    abstract suspend fun upsertError(error: ScanErrorEntity)

    @Query("DELETE FROM scan_error WHERE fileUri = :fileUri")
    abstract suspend fun deleteError(fileUri: String)

    @Query("DELETE FROM scan_error WHERE fileUri IN (:uris)")
    protected abstract suspend fun deleteErrorsChunk(uris: List<String>)

    suspend fun deleteErrors(uris: List<String>) = uris.chunked(IN_CHUNK).forEach { deleteErrorsChunk(it) }

    @Query("DELETE FROM game WHERE fileUri = :fileUri AND crc32 != :crc32")
    protected abstract suspend fun deleteOtherGameByFile(fileUri: String, crc32: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertGameIfAbsent(game: GameEntity): Long

    @Update(entity = GameEntity::class)
    protected abstract suspend fun updateScanned(fields: GameScanFields)

    /**
     * Makes [game] the only entry for its file (the file may have held another ROM, or failed, before). An existing
     * row for its CRC keeps its own cover columns (they may have changed since the scan read the row); [game]'s cover
     * is used only when the row is new.
     */
    @Transaction
    open suspend fun putGame(game: GameEntity) {
        deleteOtherGameByFile(game.fileUri, game.crc32)
        deleteError(game.fileUri)
        if (insertGameIfAbsent(game) == -1L) updateScanned(GameScanFields.of(game))
    }

    /** Every cover file a row points at. */
    @Query("SELECT coverPath FROM game WHERE coverPath IS NOT NULL")
    abstract suspend fun coverPaths(): List<String>

    /** Makes [error] the only entry for its file. */
    @Transaction
    open suspend fun putError(error: ScanErrorEntity) {
        deleteGameByFile(error.fileUri)
        upsertError(error)
    }

    /** Writes a batch of scan results in one transaction, so observers see one change per batch. */
    @Transaction
    open suspend fun putAll(games: List<GameEntity>, errors: List<ScanErrorEntity>) {
        games.forEach { putGame(it) }
        errors.forEach { putError(it) }
    }

    private companion object {
        /** SQLite caps bound variables per statement; stay well below it. */
        const val IN_CHUNK = 500
    }
}
