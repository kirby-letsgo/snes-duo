package com.kirbyletsgo.snesduo.launch

import com.kirbyletsgo.snesduo.library.rom.RomStaging
import com.kirbyletsgo.snesduo.library.scan.RomSource
import com.kirbyletsgo.snesduo.saves.SaveFolders
import java.io.File
import java.io.IOException

/**
 * Gets a library game ready to play. Does file IO: call off the main thread. [runningCrc] names the game a player may
 * still be using, whose staged ROM must survive cache cleanup.
 */
class GameLauncher(
    private val source: RomSource,
    private val stagingDir: File,
    private val savesRoot: File,
    private val runningCrc: () -> Long? = { null }
) {
    /**
     * Copies the ROM at [fileUri] to the staging folder and finds (or creates) its save folder. The CRC comes from the
     * staged copy, so a file changed since the last scan still gets the right saves. Throws IOException /
     * IllegalArgumentException with a readable message when the file can't be used (also when the folder's access
     * grant was revoked). Each game is staged to its own `<CRC32>/game.sfc`; other games' staged
     * copies (except the running game's) are deleted afterwards.
     */
    @Synchronized // the temp sweep and cleanup must not race another staging
    fun prepare(fileUri: String, fileName: String, title: String): LaunchTarget {
        // Temp files left behind by a staging the process didn't survive.
        stagingDir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") }?.forEach { it.delete() }
        val staged = try {
            source.open(fileUri).use { RomStaging.stage(it, fileName, stagingDir) }
        } catch (e: SecurityException) {
            throw IOException("Folder access was revoked — re-add the folder.", e)
        }
        cleanUp(keep = setOfNotNull(staged.crc32, runningCrc()).map(RomStaging::folderName).toSet())
        val saveDir = SaveFolders.forGame(savesRoot, title, staged.crc32)
        return LaunchTarget(staged.romFile, saveDir, staged.crc32, title)
    }

    /** Deletes staged ROMs other than [keep] (folder names), including files left by older layouts. */
    private fun cleanUp(keep: Set<String>) {
        stagingDir.listFiles()?.filter { it.name !in keep }?.forEach { it.deleteRecursively() }
    }
}
