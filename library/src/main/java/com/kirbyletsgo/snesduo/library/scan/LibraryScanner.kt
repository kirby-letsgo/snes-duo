package com.kirbyletsgo.snesduo.library.scan

import android.util.Log
import com.kirbyletsgo.snesduo.library.artwork.CoverDir
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.LibraryDao
import com.kirbyletsgo.snesduo.library.db.ScanErrorEntity
import com.kirbyletsgo.snesduo.library.rom.RomFiles
import com.kirbyletsgo.snesduo.library.rom.RomInfo
import com.kirbyletsgo.snesduo.library.rom.RomInspector
import com.kirbyletsgo.snesduo.library.rom.SnesHeader
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What a scan did. [failed] counts files that newly failed; [duplicates] counts files newly recognised as a second
 * copy of a ROM already in the library; [unreachableFolders] couldn't be listed (or suddenly listed nothing).
 */
data class ScanSummary(
    val added: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
    val failed: Int = 0,
    val unreachableFolders: List<String> = emptyList(),
    val duplicates: Int = 0
)

/**
 * Brings the database in line with the ROM folders. Incremental: a file whose size and modification time match its
 * row is not read again (an unknown modification time of 0 is never trusted). A folder that can't be listed, or that
 * was populated and now lists nothing, keeps its games (it may be an unmounted SD card).
 *
 * The same ROM may exist several times (copies, overlapping folders). The first copy found keeps the game row (an
 * existing row's file wins while it still exists); other copies get a scan error "Duplicate of <file>" so they are
 * skipped on later scans. When the file a row points to disappears, the next scan re-reads the duplicates, so one of
 * them takes over.
 */
class LibraryScanner(
    private val dao: LibraryDao,
    private val source: RomSource,
    /**
     * The cover cache, when there is one: game rows are written under its lock (so they never race a cover change)
     * and after a scan or a folder removal it loses the covers no row points at any more.
     */
    private val covers: CoverDir? = null
) {
    private val lock = Mutex()

    suspend fun scanAll(): ScanSummary = lock.withLock {
        withContext(Dispatchers.IO) { Scan().run().also { sweepCovers() } }
    }

    /** Forgets a folder; waits for a running scan so it can't bring the folder's games back. */
    suspend fun removeFolder(uri: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            dao.removeFolder(uri)
            sweepCovers()
        }
    }

    private suspend fun <T> coverLocked(block: suspend () -> T): T {
        val lock = covers?.lock ?: return block()
        return lock.withLock { block() }
    }

    private suspend fun sweepCovers() {
        val covers = covers ?: return
        covers.lock.withLock { covers.deleteUnreferenced(dao.coverPaths()) }
    }

    /**
     * Writes a folder's results. A row that already exists keeps its cover columns (see [LibraryDao.putGame]); a new
     * row's cover, carried from a row this scan deleted, is checked under the cover lock that its file still exists.
     */
    private suspend fun commit(games: List<GameEntity>, errors: List<ScanErrorEntity>) = coverLocked {
        val checked = games.map { game ->
            val (path, state) = CoverDir.carried(game.coverPath, game.coverState)
            game.copy(coverPath = path, coverState = state)
        }
        dao.putAll(checked, errors)
    }

    private inner class Scan {
        private val listings = LinkedHashMap<String, List<RomDocument>>()
        private val unreachable = mutableListOf<String>()
        private val owners = HashMap<Long, GameEntity>()

        /** Rows deleted because their file went away, by CRC: a renamed or moved file takes its cover from here. */
        private val gone = HashMap<Long, GameEntity>()
        private var primaryLost = false
        private var added = 0
        private var updated = 0
        private var removed = 0
        private var failed = 0
        private var duplicates = 0

        suspend fun run(): ScanSummary {
            for (folder in dao.folders().map { it.uri }.sorted()) list(folder)
            for (folder in listings.keys) removeGone(folder)
            for (duplicatePass in listOf(false, true)) {
                for (folder in listings.keys) indexFolder(folder, duplicatePass)
            }
            return ScanSummary(added, updated, removed, failed, unreachable, duplicates)
        }

        @Suppress("TooGenericExceptionCaught") // a misbehaving provider must not abort the whole scan
        private suspend fun list(folder: String) {
            val docs = try {
                source.list(folder)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                return markUnreachable(folder, e.message)
            } catch (e: SecurityException) {
                return markUnreachable(folder, e.message)
            } catch (e: RuntimeException) {
                return markUnreachable(folder, e.message)
            }
            if (docs.isEmpty() && hasRows(folder)) return markUnreachable(folder, "listed nothing but had games")
            listings[folder] = docs
        }

        private suspend fun hasRows(folder: String) =
            dao.gamesInFolder(folder).isNotEmpty() || dao.errorsInFolder(folder).isNotEmpty()

        private fun markUnreachable(folder: String, why: String?) {
            Log.w(TAG, "ROM folder unreadable: $folder ($why)")
            unreachable += folder
        }

        private suspend fun removeGone(folder: String) {
            val seen = listings.getValue(folder).mapTo(HashSet()) { it.uri }
            val goneGames = dao.gamesInFolder(folder).filter { it.fileUri !in seen }
            val goneErrors = dao.errorsInFolder(folder).map { it.fileUri }.filter { it !in seen }
            goneGames.forEach { gone[it.crc32] = it }
            dao.deleteGameFiles(goneGames.map { it.fileUri })
            dao.deleteErrors(goneErrors)
            if (goneGames.isNotEmpty()) primaryLost = true
            removed += goneGames.size
        }

        private suspend fun indexFolder(folder: String, duplicatePass: Boolean) {
            val games = dao.gamesInFolder(folder).associateBy { it.fileUri }
            val errors = dao.errorsInFolder(folder).associateBy { it.fileUri }
            val newGames = mutableListOf<GameEntity>()
            val newErrors = mutableListOf<ScanErrorEntity>()
            val todo = listings.getValue(folder).sortedBy { it.uri }.filter { doc ->
                val error = errors[doc.uri]
                val isDuplicate = error != null && error.message.startsWith(DUPLICATE_OF)
                isDuplicate == duplicatePass && needsRead(doc, games[doc.uri], error, isDuplicate)
            }
            for (doc in todo) {
                val error = errors[doc.uri]
                val known = games[doc.uri]
                when (val result = inspect(doc)) {
                    is Inspection.Failed -> {
                        failed++
                        newErrors += error(folder, doc, result.reason)
                    }
                    is Inspection.Ok -> record(folder, doc, result, known, newGames, newErrors)
                }
            }
            if (newGames.isNotEmpty() || newErrors.isNotEmpty()) commit(newGames, newErrors)
        }

        private fun needsRead(
            doc: RomDocument,
            game: GameEntity?,
            error: ScanErrorEntity?,
            duplicate: Boolean
        ): Boolean {
            val trusted = when {
                doc.lastModified == 0L -> false
                game != null -> game.sizeBytes == doc.sizeBytes && game.lastModified == doc.lastModified
                error != null -> error.sizeBytes == doc.sizeBytes && error.lastModified == doc.lastModified
                else -> false
            }
            // A duplicate gets another chance when a game row went away: it may be the new owner.
            return !trusted || (duplicate && primaryLost)
        }

        private suspend fun record(
            folder: String,
            doc: RomDocument,
            ok: Inspection.Ok,
            known: GameEntity?,
            newGames: MutableList<GameEntity>,
            newErrors: MutableList<ScanErrorEntity>
        ) {
            val crc = ok.info.crc32
            val owner = owners[crc] ?: dao.game(crc)
            if (known != null && known.crc32 != crc) primaryLost = true
            if (owner == null || owner.fileUri == doc.uri) {
                val game = gameEntity(folder, doc, ok.info, ok.header, owner ?: gone[crc])
                owners[crc] = game
                newGames += game
                if (known != null) updated++ else added++
            } else {
                owners[crc] = owner
                duplicates++
                newErrors += error(folder, doc, DUPLICATE_OF + owner.fileName)
            }
        }

        private fun error(folder: String, doc: RomDocument, message: String) =
            ScanErrorEntity(doc.uri, doc.name, folder, message, doc.sizeBytes, doc.lastModified)
    }

    private sealed interface Inspection {
        class Ok(val info: RomInfo, val header: SnesHeader) : Inspection

        class Failed(val reason: String) : Inspection
    }

    @Suppress("TooGenericExceptionCaught") // same: one bad file becomes a scan error
    private fun inspect(doc: RomDocument): Inspection = try {
        val info = RomInspector.inspect(source.open(doc.uri).use { RomFiles.read(it, doc.name) })
        info.header?.let { Inspection.Ok(info, it) } ?: Inspection.Failed("Too small to be a SNES ROM")
    } catch (e: IOException) {
        Inspection.Failed(e.message ?: "Couldn't read this file")
    } catch (e: IllegalArgumentException) {
        Inspection.Failed(e.message ?: "Not a SNES ROM")
    } catch (ignored: SecurityException) {
        Inspection.Failed("No permission to read this file")
    } catch (e: RuntimeException) {
        Log.w(TAG, "Unexpected failure reading ${doc.uri}", e)
        Inspection.Failed("Couldn't read this file")
    }

    private fun gameEntity(
        folderUri: String,
        doc: RomDocument,
        info: RomInfo,
        header: SnesHeader,
        previous: GameEntity?
    ) = GameEntity(
        crc32 = info.crc32,
        title = RomFiles.titleFromFileName(doc.name),
        headerTitle = header.title,
        country = header.country,
        video = header.video.name,
        mapMode = header.mapMode.name,
        chip = header.chip,
        sramBytes = header.sramBytes,
        battery = header.battery,
        fileUri = doc.uri,
        fileName = doc.name,
        folderUri = folderUri,
        sizeBytes = doc.sizeBytes,
        lastModified = doc.lastModified,
        coverPath = previous?.coverPath,
        coverState = previous?.coverState ?: 0
    )

    private companion object {
        const val TAG = "LibraryScanner"
        const val DUPLICATE_OF = "Duplicate of "
    }
}
