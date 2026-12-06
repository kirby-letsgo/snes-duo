package com.kirbyletsgo.snesduo.launch

import com.kirbyletsgo.snesduo.library.rom.RomStaging
import com.kirbyletsgo.snesduo.library.scan.RomSource
import com.kirbyletsgo.snesduo.saves.SaveFolders
import java.io.File
import java.io.IOException

/** Gets a library game ready to play. Does file IO: call off the main thread. */
class GameLauncher(private val source: RomSource, private val stagingDir: File, private val savesRoot: File) {
    /**
     * Copies the ROM at [fileUri] to the staging folder and finds (or creates) its save folder. The CRC comes from the
     * staged copy, so a file changed since the last scan still gets the right saves. Throws IOException /
     * IllegalArgumentException with a readable message when the file can't be used (also when the folder's access
     * grant was revoked). Serialized, since every game is staged to the same file.
     */
    @Synchronized // every game is staged to the same game.sfc
    fun prepare(fileUri: String, fileName: String, title: String): LaunchTarget {
        // Temp files left behind by a staging the process didn't survive.
        stagingDir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") }?.forEach { it.delete() }
        val staged = try {
            source.open(fileUri).use { RomStaging.stage(it, fileName, stagingDir) }
        } catch (e: SecurityException) {
            throw IOException("Folder access was revoked — re-add the folder.", e)
        }
        val saveDir = SaveFolders.forGame(savesRoot, title, staged.crc32)
        return LaunchTarget(staged.romFile, saveDir, staged.crc32, title)
    }
}
