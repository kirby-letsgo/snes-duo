package com.kirbyletsgo.snesduo.artwork

import com.kirbyletsgo.snesduo.library.artwork.ArtworkNames
import com.kirbyletsgo.snesduo.library.artwork.CoverDir
import com.kirbyletsgo.snesduo.library.db.CoverState
import com.kirbyletsgo.snesduo.library.db.LibraryDao
import com.kirbyletsgo.snesduo.saves.AtomicFiles
import java.io.File
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The cover cache: `<dir>/<CRC8>-<millis>[-n].webp`, one per game, with its path and state in the game row. Every
 * store gets a name no file has, so a path on screen never changes content. Each change runs whole (NonCancellable)
 * and one at a time (a Mutex), and the row is updated before older files go, so it never points at a deleted file.
 * File IO: call off the main thread.
 */
class Covers(
    private val dir: File,
    private val dao: LibraryDao,
    /** Shared with the library scanner ([CoverDir.lock]), so a scan's row writes never race a cover change. */
    private val mutex: Mutex = Mutex(),
    private val clock: () -> Long = System::currentTimeMillis
) {
    constructor(covers: CoverDir, dao: LibraryDao) : this(covers.dir, dao, covers.lock)

    /** Keeps [webp] as [crc32]'s cover and returns its path. */
    suspend fun store(crc32: Long, webp: ByteArray): String = change {
        dir.mkdirs()
        val file = freshFile(crc32)
        AtomicFiles.write(file, webp)
        dao.setCover(crc32, file.path, CoverState.SET)
        deleteFiles(crc32, keep = file)
        file.path
    }

    /**
     * Scrape library's [store]: keeps [webp] only while the game still waits for a cover (NONE or NOT_FOUND). When
     * the player changed it meanwhile (Remove, a cover picked on the Cover page), the new file is deleted and the
     * result is null.
     */
    suspend fun storeIfWaiting(crc32: Long, webp: ByteArray): String? = change {
        dir.mkdirs()
        val file = freshFile(crc32)
        AtomicFiles.write(file, webp)
        if (dao.setCoverIfWaiting(crc32, file.path, CoverState.SET) == 0) {
            file.delete()
            null
        } else {
            deleteFiles(crc32, keep = file)
            file.path
        }
    }

    /** Whether the game still waits for a cover (NONE or NOT_FOUND), as Scrape library's writes require. */
    suspend fun stillWaiting(crc32: Long): Boolean =
        dao.game(crc32)?.coverState.let { it == CoverState.NONE || it == CoverState.NOT_FOUND }

    /** The player removed it: Scrape library leaves the game alone until [reset]. */
    suspend fun remove(crc32: Long) = change {
        dao.setCover(crc32, null, CoverState.REMOVED)
        deleteFiles(crc32, keep = null)
    }

    /** Forgets the game's cover: Scrape library looks again, ScreenScraper included. */
    suspend fun reset(crc32: Long) = change {
        dao.setCover(crc32, null, CoverState.NONE)
        deleteFiles(crc32, keep = null)
    }

    /**
     * ScreenScraper has nothing usable for the ROM: Scrape library checks only the artwork folder until [reset].
     * Only Scrape library sets it, so it's written only while the game still waits for a cover; false when the
     * player changed it meanwhile.
     */
    suspend fun notFound(crc32: Long): Boolean = change { dao.setCoverIfWaiting(crc32, null, CoverState.NOT_FOUND) > 0 }

    private suspend fun <T> change(block: suspend () -> T): T =
        withContext(NonCancellable) { mutex.withLock { block() } }

    private fun freshFile(crc32: Long): File {
        val base = "${ArtworkNames.crcName(crc32)}-${clock()}"
        var file = File(dir, "$base.webp")
        var n = 1
        while (file.exists()) file = File(dir, "$base-${n++}.webp")
        return file
    }

    private fun deleteFiles(crc32: Long, keep: File?) {
        val prefix = ArtworkNames.crcName(crc32) + "-"
        dir.listFiles { f -> f.name.startsWith(prefix) && f != keep }?.forEach { it.delete() }
    }
}
