package com.kirbyletsgo.snesduo.library.scan

import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.LibraryDao
import com.kirbyletsgo.snesduo.library.db.ScanErrorEntity
import com.kirbyletsgo.snesduo.library.rom.RomFiles
import com.kirbyletsgo.snesduo.library.rom.RomInfo
import com.kirbyletsgo.snesduo.library.rom.RomInspector
import com.kirbyletsgo.snesduo.library.rom.SnesHeader
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What a scan did. [failed] counts files that newly failed; [unreachableFolders] couldn't be listed at all. */
data class ScanSummary(
    val added: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
    val failed: Int = 0,
    val unreachableFolders: List<String> = emptyList()
) {
    operator fun plus(other: ScanSummary) = ScanSummary(
        added + other.added,
        updated + other.updated,
        removed + other.removed,
        failed + other.failed,
        unreachableFolders + other.unreachableFolders
    )
}

/**
 * Brings the database in line with the ROM folders. Incremental: a file whose size and modification time match its
 * row is not read again. A folder that can't be listed keeps its games (it may be an unmounted SD card).
 */
class LibraryScanner(private val dao: LibraryDao, private val source: RomSource) {
    private val lock = Mutex()

    suspend fun scanAll(): ScanSummary = lock.withLock {
        withContext(Dispatchers.IO) {
            var total = ScanSummary()
            for (folder in dao.folders()) total += scanFolder(folder.uri)
            total
        }
    }

    private suspend fun scanFolder(folderUri: String): ScanSummary {
        val docs = try {
            source.list(folderUri).filter { RomFiles.isScannable(it.name) }
        } catch (e: IOException) {
            return unreachable(folderUri, e)
        } catch (e: SecurityException) {
            return unreachable(folderUri, e)
        }
        val games = dao.gamesInFolder(folderUri).associateBy { it.fileUri }
        val errors = dao.errorsInFolder(folderUri).associateBy { it.fileUri }
        var summary = ScanSummary()
        for (doc in docs) {
            val unchanged = games[doc.uri]?.let { it.sizeBytes == doc.sizeBytes && it.lastModified == doc.lastModified }
                ?: errors[doc.uri]?.let { it.sizeBytes == doc.sizeBytes && it.lastModified == doc.lastModified }
                ?: false
            if (!unchanged) summary += index(folderUri, doc, known = doc.uri in games)
        }
        val seen = docs.mapTo(HashSet()) { it.uri }
        val goneGames = games.values.filter { it.fileUri !in seen }.map { it.crc32 }
        if (goneGames.isNotEmpty()) dao.deleteGames(goneGames)
        val goneErrors = errors.keys.filter { it !in seen }
        if (goneErrors.isNotEmpty()) dao.deleteErrors(goneErrors)
        return summary + ScanSummary(removed = goneGames.size)
    }

    private fun unreachable(folderUri: String, cause: Exception): ScanSummary {
        System.err.println("ROM folder unreadable: $folderUri (${cause.message})")
        return ScanSummary(unreachableFolders = listOf(folderUri))
    }

    private suspend fun index(folderUri: String, doc: RomDocument, known: Boolean): ScanSummary =
        when (val result = inspect(doc)) {
            is Inspection.Ok -> {
                val previous = dao.game(result.info.crc32)
                dao.putGame(gameEntity(folderUri, doc, result.info, result.header, previous))
                if (known) ScanSummary(updated = 1) else ScanSummary(added = 1)
            }
            is Inspection.Failed -> {
                dao.putError(
                    ScanErrorEntity(doc.uri, doc.name, folderUri, result.reason, doc.sizeBytes, doc.lastModified)
                )
                ScanSummary(failed = 1)
            }
        }

    private sealed interface Inspection {
        class Ok(val info: RomInfo, val header: SnesHeader) : Inspection

        class Failed(val reason: String) : Inspection
    }

    private fun inspect(doc: RomDocument): Inspection = try {
        val info = RomInspector.inspect(source.open(doc.uri).use { RomFiles.read(it, doc.name) })
        info.header?.let { Inspection.Ok(info, it) } ?: Inspection.Failed("Too small to be a SNES ROM")
    } catch (e: IOException) {
        Inspection.Failed(e.message ?: "Couldn't read this file")
    } catch (e: IllegalArgumentException) {
        Inspection.Failed(e.message ?: "Not a SNES ROM")
    } catch (ignored: SecurityException) {
        Inspection.Failed("No permission to read this file")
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
}
