package com.kirbyletsgo.snesduo.artwork

import android.util.Log
import com.kirbyletsgo.snesduo.library.artwork.ArtworkFolderIndex
import com.kirbyletsgo.snesduo.library.artwork.ArtworkFolderSource
import com.kirbyletsgo.snesduo.library.artwork.CoverImages
import com.kirbyletsgo.snesduo.library.artwork.ScreenScraperClient
import com.kirbyletsgo.snesduo.library.artwork.ScreenScraperRegions
import com.kirbyletsgo.snesduo.library.artwork.SsFailure
import com.kirbyletsgo.snesduo.library.artwork.SsGame
import com.kirbyletsgo.snesduo.library.artwork.SsResult
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.rom.RomIdentities
import com.kirbyletsgo.snesduo.library.rom.RomIdentity
import com.kirbyletsgo.snesduo.library.rom.RomNames
import com.kirbyletsgo.snesduo.library.scan.RomSource
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** What looking for one game's cover did. */
sealed interface CoverOutcome {
    data object Found : CoverOutcome

    /**
     * Nothing matched. [byScreenScraper]: ScreenScraper said it has nothing usable (404 on jeuInfos, no box-2D, or
     * 404 on the image); only then does Scrape library mark the game NOT_FOUND.
     */
    data class NotFound(val byScreenScraper: Boolean) : CoverOutcome

    /** [stopsRun]: the same will happen for every game (quota, credentials…), so Scrape library stops. */
    data class Failed(val reason: String, val stopsRun: Boolean = false) : CoverOutcome

    /** Scrape library only: the player changed this game's cover on its Cover page meanwhile, so it was left alone. */
    data object Skipped : CoverOutcome
}

/**
 * Finds a game's cover in the artwork folder (spec §8 provider 1) and on ScreenScraper (provider 2), and keeps it
 * through [covers]. A null [screenScraper] (no developer credentials in this build) or no artwork folder is simply
 * not asked. The folder needs only the ROM's names; the ROM is read and hashed only when ScreenScraper is asked
 * (spec §5). Every entry point turns any failure into that game's [CoverOutcome.Failed]. Blocking file and network
 * IO: call on Dispatchers.IO.
 */
class CoverFinder(
    private val roms: RomSource,
    private val artwork: ArtworkFolderSource,
    private val artworkFolder: suspend () -> String?,
    private val screenScraper: ScreenScraperClient?,
    private val covers: Covers,
    private val encode: (ByteArray) -> ByteArray? = CoverImages::encode
) {
    /**
     * The artwork folder's images; null when none is set. Throws IOException when one is set but can't be read (a
     * revoked grant, a removed SD card), so callers say so instead of quietly skipping it.
     */
    suspend fun loadFolder(): ArtworkFolderIndex? {
        val uri = artworkFolder() ?: return null
        return try {
            ArtworkFolderIndex(artwork.list(uri))
        } catch (e: SecurityException) {
            throw IOException("The artwork folder can't be read", e)
        }
    }

    /** Scrape library, a game with no cover yet: the artwork folder, then ScreenScraper. */
    suspend fun auto(game: GameEntity, folder: ArtworkFolderIndex?): CoverOutcome = guarded {
        val inFolder = folder?.let { folderLookup(game, it, SCRAPE) } ?: CoverOutcome.NotFound(byScreenScraper = false)
        val client = screenScraper
        val settled = inFolder == CoverOutcome.Found || inFolder == CoverOutcome.Skipped
        if (settled || client == null) inFolder else screenScraperLookup(game, client, SCRAPE)
    }

    /** Scrape library, a game ScreenScraper has nothing for: the artwork folder only. */
    suspend fun folderOnly(game: GameEntity, folder: ArtworkFolderIndex): CoverOutcome =
        guarded { folderLookup(game, folder, SCRAPE) }

    /** Cover › Use the artwork folder. */
    suspend fun fromFolderOnly(game: GameEntity): CoverOutcome = guarded {
        val folder = try {
            loadFolder()
        } catch (ignored: IOException) {
            null
        }
        if (folder == null) CoverOutcome.Failed(FOLDER_UNREADABLE) else folderLookup(game, folder, PLAYER)
    }

    /** Cover › Find on ScreenScraper (by the ROM's checksums). */
    suspend fun fromScreenScraperOnly(game: GameEntity): CoverOutcome = guarded {
        val client = screenScraper ?: return@guarded CoverOutcome.NotFound(byScreenScraper = false)
        screenScraperLookup(game, client, PLAYER)
    }

    /** Cover › Search ScreenScraper by name. */
    suspend fun search(query: String): SsResult<List<SsGame>> = screenScraper?.search(query) ?: SsResult.NotFound

    /** The box of a game the player picked from the search, in [game]'s region order. */
    suspend fun fromSsGame(game: GameEntity, picked: SsGame): CoverOutcome = guarded {
        val client = screenScraper
        if (client == null) CoverOutcome.NotFound(byScreenScraper = false) else boxOf(game, picked, client, PLAYER)
    }

    private suspend fun screenScraperLookup(
        game: GameEntity,
        client: ScreenScraperClient,
        byScrape: Boolean
    ): CoverOutcome {
        val rom = identify(game) ?: return CoverOutcome.Failed(UNREADABLE)
        // Hashing takes a while: a cover picked or removed meanwhile shouldn't cost ScreenScraper quota.
        if (byScrape && !covers.stillWaiting(game.crc32)) return CoverOutcome.Skipped
        return when (val info = client.gameInfo(rom)) {
            is SsResult.Ok -> boxOf(game, info.value, client, byScrape)
            SsResult.NotFound -> CoverOutcome.NotFound(byScreenScraper = true)
            is SsResult.Failed -> failed(info.reason)
        }
    }

    private suspend fun boxOf(
        game: GameEntity,
        picked: SsGame,
        client: ScreenScraperClient,
        byScrape: Boolean
    ): CoverOutcome {
        val media = ScreenScraperRegions.pickBox(picked.medias, ScreenScraperRegions.chain(game.country))
            ?: return CoverOutcome.NotFound(byScreenScraper = true)
        return when (val image = client.download(media)) {
            is SsResult.Ok -> keep(game, image.value, byScrape)
            SsResult.NotFound -> CoverOutcome.NotFound(byScreenScraper = true)
            is SsResult.Failed -> failed(image.reason)
        }
    }

    /** Matches by the zip's own name and the ROM's name inside it, then the header title, then the CRC32. */
    private suspend fun folderLookup(game: GameEntity, folder: ArtworkFolderIndex, byScrape: Boolean): CoverOutcome {
        val names = names(game) ?: return CoverOutcome.Failed(UNREADABLE)
        val image = folder.match(listOf(names.containerName, names.romName).distinct(), game.headerTitle, game.crc32)
            ?: return CoverOutcome.NotFound(byScreenScraper = false)
        val bytes = try {
            artwork.open(image.uri).use { CoverImages.readBounded(it) }
        } catch (ignored: IOException) {
            null
        } catch (ignored: SecurityException) {
            null
        }
        return if (bytes == null) CoverOutcome.Failed(FOLDER_IMAGE_UNUSABLE) else keep(game, bytes, byScrape)
    }

    /** Scrape library's stores are conditional ([Covers.storeIfWaiting]); the Cover page's always land. */
    private suspend fun keep(game: GameEntity, bytes: ByteArray, byScrape: Boolean): CoverOutcome {
        val webp = encode(bytes) ?: return CoverOutcome.Failed(NOT_AN_IMAGE)
        if (!byScrape) {
            covers.store(game.crc32, webp)
            return CoverOutcome.Found
        }
        return if (covers.storeIfWaiting(game.crc32, webp) != null) CoverOutcome.Found else CoverOutcome.Skipped
    }

    private fun names(game: GameEntity): RomNames? = readRom(game) { RomIdentities.names(it, game.fileName) }

    private fun identify(game: GameEntity): RomIdentity? = readRom(game) { RomIdentities.read(it, game.fileName) }

    private fun <T> readRom(game: GameEntity, read: (java.io.InputStream) -> T): T? = try {
        roms.open(game.fileUri).use(read)
    } catch (ignored: IOException) {
        null
    } catch (ignored: IllegalArgumentException) {
        null
    } catch (ignored: SecurityException) {
        null
    }

    private fun failed(reason: SsFailure) = CoverOutcome.Failed(reason.message, reason.stopsRun)

    /** One game's failure of any kind (disk full, Room, a parser bug) is that game's Failed, never a crash. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun guarded(block: suspend () -> CoverOutcome): CoverOutcome = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Log.w(TAG, "Cover lookup failed: ${e.javaClass.simpleName}")
        CoverOutcome.Failed(SAVE_FAILED)
    } catch (e: RuntimeException) {
        Log.w(TAG, "Cover lookup failed: ${e.javaClass.simpleName}")
        CoverOutcome.Failed(UNEXPECTED)
    }

    companion object {
        const val UNREADABLE = "Couldn't read the ROM file"
        const val FOLDER_UNREADABLE = "Couldn't read the artwork folder"
        const val FOLDER_IMAGE_UNUSABLE = "The artwork folder's image couldn't be read"
        const val NOT_AN_IMAGE = "The image couldn't be used"
        const val SAVE_FAILED = "The cover couldn't be saved"
        const val UNEXPECTED = "Something went wrong looking for this cover"
        private const val TAG = "Covers"

        /** Who a lookup is for: Scrape library (conditional writes) or the player on the Cover page. */
        private const val SCRAPE = true
        private const val PLAYER = false
    }
}
