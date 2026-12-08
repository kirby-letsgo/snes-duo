package com.kirbyletsgo.snesduo.artwork

import android.util.Log
import com.kirbyletsgo.snesduo.library.artwork.ArtworkFolderIndex
import com.kirbyletsgo.snesduo.library.db.CoverState
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.LibraryDao
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Scrape library's progress. [ran]: at least one run started in this process. */
data class ScrapeProgress(
    val ran: Boolean = false,
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val found: Int = 0,
    val notFound: Int = 0,
    val failed: Int = 0,
    val stopReason: String? = null,
    val cancelled: Boolean = false
) {
    fun after(outcome: CoverOutcome): ScrapeProgress = when (outcome) {
        CoverOutcome.Found -> copy(done = done + 1, found = found + 1)
        is CoverOutcome.NotFound -> copy(done = done + 1, notFound = notFound + 1)
        is CoverOutcome.Failed -> copy(done = done + 1, failed = failed + 1)
        CoverOutcome.Skipped -> copy(done = done + 1)
    }
}

/**
 * Settings › Cover art › Scrape library, one game at a time, with progress:
 * - games with no cover yet (NONE): the artwork folder, then ScreenScraper;
 * - games ScreenScraper has nothing for (NOT_FOUND): the artwork folder only, and only when one is set.
 *
 * Cancel stops after the current game. Each game's result is in its row, so the next run continues with the games
 * still left. A per-game failure (unreadable file, network blip, disk full) is counted and the run goes on; one that
 * would hit every game (quota, credentials, closed) stops it with its reason.
 */
class LibraryScrape(
    private val dao: LibraryDao,
    private val finder: CoverFinder,
    private val covers: Covers,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO
) {
    private val state = MutableStateFlow(ScrapeProgress())
    val progress: StateFlow<ScrapeProgress> = state

    @Volatile private var job: Job? = null

    /** Starts a run unless one is going. */
    fun start() {
        if (job?.isActive == true) return
        // Assigned before it starts, so a cancel() from inside the run always finds it.
        job = scope.launch(io, CoroutineStart.LAZY) { run() }.also { it.start() }
    }

    fun cancel() {
        job?.cancel()
    }

    /** Waits for the current run to end. */
    suspend fun join() {
        job?.join()
    }

    @Suppress("TooGenericExceptionCaught") // a document provider that throws ends the run with a reason, not a crash
    private suspend fun run() {
        state.value = ScrapeProgress(ran = true, running = true)
        try {
            val folder = try {
                finder.loadFolder()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                // Set but unreadable (e.g. its grant was revoked): say so rather than quietly skip its games.
                stopUnreadable(e)
                return
            } catch (e: RuntimeException) {
                stopUnreadable(e)
                return
            }
            val games = dao.gamesToScrape().filter { it.coverState == CoverState.NONE || folder != null }
            state.update { it.copy(total = games.size) }
            for (game in games) {
                currentCoroutineContext().ensureActive()
                val outcome = scrapeOne(game, folder)
                state.update { it.after(outcome) }
                if (outcome is CoverOutcome.Failed && outcome.stopsRun) {
                    state.update { it.copy(stopReason = outcome.reason) }
                    break
                }
            }
        } catch (e: CancellationException) {
            state.update { it.copy(cancelled = true) }
            throw e
        } finally {
            state.update { it.copy(running = false) }
        }
    }

    private fun stopUnreadable(e: Exception) {
        Log.w(TAG, "Artwork folder listing failed: ${e.javaClass.simpleName}")
        state.update { it.copy(stopReason = CoverFinder.FOLDER_UNREADABLE) }
    }

    /** One game. A ScreenScraper "nothing usable" is remembered (NOT_FOUND); any failure is that game's alone. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun scrapeOne(game: GameEntity, folder: ArtworkFolderIndex?): CoverOutcome = try {
        val outcome = if (game.coverState == CoverState.NOT_FOUND && folder != null) {
            finder.folderOnly(game, folder)
        } else {
            finder.auto(game, folder)
        }
        // Remembered only while the game still waits for a cover: a Remove or pick meanwhile wins.
        val changedMeanwhile =
            outcome is CoverOutcome.NotFound && outcome.byScreenScraper && !covers.notFound(game.crc32)
        if (changedMeanwhile) CoverOutcome.Skipped else outcome
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Log.w(TAG, "Scrape failed for a game: ${e.javaClass.simpleName}")
        CoverOutcome.Failed(CoverFinder.SAVE_FAILED)
    } catch (e: RuntimeException) {
        Log.w(TAG, "Scrape failed for a game: ${e.javaClass.simpleName}")
        CoverOutcome.Failed(CoverFinder.UNEXPECTED)
    }

    private companion object {
        const val TAG = "Covers"
    }
}
