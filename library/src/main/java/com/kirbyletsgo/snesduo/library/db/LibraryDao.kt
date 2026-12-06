package com.kirbyletsgo.snesduo.library.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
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
    abstract suspend fun deleteGames(crcs: List<Long>)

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
    abstract suspend fun deleteErrors(uris: List<String>)

    /** Makes [game] the only entry for its file (the file may have held another ROM, or failed, before). */
    @Transaction
    open suspend fun putGame(game: GameEntity) {
        deleteGameByFile(game.fileUri)
        deleteError(game.fileUri)
        upsertGame(game)
    }

    /** Makes [error] the only entry for its file. */
    @Transaction
    open suspend fun putError(error: ScanErrorEntity) {
        deleteGameByFile(error.fileUri)
        upsertError(error)
    }
}
