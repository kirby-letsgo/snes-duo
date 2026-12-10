package com.kirbyletsgo.snesduo.ui.cover

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.kirbyletsgo.snesduo.artwork.CoverFinder
import com.kirbyletsgo.snesduo.artwork.CoverOutcome
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.library.artwork.ArtworkNames
import com.kirbyletsgo.snesduo.library.artwork.ScreenScraperRegions
import com.kirbyletsgo.snesduo.library.artwork.SsGame
import com.kirbyletsgo.snesduo.library.artwork.SsResult
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.ui.ControllerDialog
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.DialogButton
import com.kirbyletsgo.snesduo.ui.library.shelf.HostsShelf
import com.kirbyletsgo.snesduo.ui.settings.LinkRow
import com.kirbyletsgo.snesduo.ui.settings.NoteText
import com.kirbyletsgo.snesduo.ui.settings.SettingsScaffold
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** SNES boxes are landscape, close to the library card's 1.4. */
private const val COVER_ASPECT = 1.4f

/**
 * The name search's state: results null until the first search. [request] tags the search in flight, so a reply
 * that comes back after the dialog was closed, reopened or searched again is dropped.
 */
data class CoverSearch(
    val query: String,
    val results: List<SsGame>? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val request: Long = 0
) {
    /** This search once the reply to [request] arrived; unchanged when that's not the search in flight. */
    fun settle(request: Long, result: SsResult<List<SsGame>>): CoverSearch = when {
        request != this.request || !busy -> this
        result is SsResult.Ok -> copy(busy = false, results = result.value)
        result is SsResult.Failed -> copy(busy = false, error = result.reason.message)
        else -> copy(busy = false, results = emptyList())
    }
}

/**
 * ⋮ › Cover (touch) or Game settings › Cover (controller): this game's cover and where to get one: the artwork
 * folder, ScreenScraper by checksum or by name, remove (Scrape library then leaves it alone) or reset.
 */
class CoverActivity :
    ComponentActivity(),
    HostsShelf {
    private var busy by mutableStateOf(false)
    private var search by mutableStateOf<CoverSearch?>(null)
    private var searchJob: Job? = null

    /** Tags each search dialog and each search in it ([CoverSearch.request]). */
    private var searches = 0L
    private val snackbar = SnackbarHostState()

    /** CoverFinder already turns failures into outcomes; this is the last guard, so a page action never crashes. */
    private val failures = CoroutineExceptionHandler { _, e ->
        Log.w("Covers", "Cover page action failed: ${e.javaClass.simpleName}")
        search = search?.copy(busy = false, error = CoverFinder.UNEXPECTED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!intent.hasExtra(EXTRA_CRC)) {
            finish()
            return
        }
        val crc = intent.getLongExtra(EXTRA_CRC, 0L)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val game by remember { graph.database.library().observeGame(crc) }
                    .collectAsStateWithLifecycle(initialValue = null)
                val settings by graph.settings.settings.collectAsStateWithLifecycle(initialValue = null)
                val g = game ?: return@MaterialTheme
                val scrape by graph.libraryScrape.progress.collectAsStateWithLifecycle()
                val options = CoverOptions(settings?.artworkFolder != null, graph.hasScreenScraper)
                CoverScreen(g, options, busy, scrape.running, snackbar, actions(g), onBack = ::finish)
                search?.let { s ->
                    val chain = ScreenScraperRegions.chain(g.country)
                    CoverSearchDialog(
                        s,
                        label = { CoverTexts.resultLabel(it, chain) },
                        onSearch = ::runSearch,
                        onPick = { picked -> pick(g, picked) },
                        onDismiss = { openSearch(null) }
                    )
                }
            }
        }
    }

    private fun actions(game: GameEntity) = mapOf<CoverRow, () -> Unit>(
        CoverRow.FOLDER to { work { graph.coverFinder.fromFolderOnly(game) } },
        CoverRow.SCREENSCRAPER to { work { graph.coverFinder.fromScreenScraperOnly(game) } },
        CoverRow.SEARCH to { openSearch(CoverSearch(ArtworkNames.withoutTags(game.title))) },
        CoverRow.REMOVE to { work { graph.covers.remove(game.crc32).let { null } } },
        CoverRow.RESET to { work { graph.covers.reset(game.crc32).let { null } } }
    )

    /** Runs one lookup or change at a time, off the main thread; its outcome goes to the snackbar. */
    private fun work(job: suspend () -> CoverOutcome?) {
        if (busy) return
        busy = true
        lifecycleScope.launch(failures) {
            try {
                val outcome = withContext(Dispatchers.IO) { job() }
                outcome?.let { launch { snackbar.showSnackbar(CoverTexts.outcome(it)) } }
            } finally {
                busy = false
            }
        }
    }

    private fun runSearch(query: String) {
        val current = search ?: return
        if (current.busy || query.isBlank()) return
        val request = ++searches
        search = current.copy(query = query, busy = true, error = null, request = request)
        searchJob = lifecycleScope.launch(failures) {
            val result = withContext(Dispatchers.IO) { graph.coverFinder.search(query) }
            search = search?.settle(request, result)
        }
    }

    /** Opens a fresh search dialog, or closes it ([next] null); a search still in flight is dropped. */
    private fun openSearch(next: CoverSearch?) {
        searchJob?.cancel()
        searchJob = null
        search = next?.copy(request = ++searches)
    }

    private fun pick(game: GameEntity, picked: SsGame) {
        openSearch(null)
        work { graph.coverFinder.fromSsGame(game, picked) }
    }

    // androidx marks ComponentActivity.dispatchKeyEvent @RestrictTo, but overriding it is the intended way.
    // Gamepad buttons nothing handled are swallowed: Android's default key map would turn them into BACK.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        ControllerNav.dispatch(event) { super.dispatchKeyEvent(it) }

    companion object {
        private const val EXTRA_CRC = "crc32"

        fun intent(context: Context, crc32: Long): Intent =
            Intent(context, CoverActivity::class.java).putExtra(EXTRA_CRC, crc32)
    }
}

/**
 * Laid out for the RP Duo's top screen (832×468 dp): the cover on the left, the actions on the right. The first
 * action takes focus, and again whenever the rows change (Remove and Reset come and go).
 */
@Composable
fun CoverScreen(
    game: GameEntity,
    options: CoverOptions,
    busy: Boolean,
    scrapeRunning: Boolean,
    snackbar: SnackbarHostState,
    actions: Map<CoverRow, () -> Unit>,
    onBack: () -> Unit
) {
    val rows = CoverTexts.rows(game, options)
    val first = remember { FocusRequester() }
    LaunchedEffect(rows) { runCatching { first.requestFocus() } }
    SettingsScaffold("Cover · ${game.title}", onBack, snackbar = snackbar) { padding ->
        Row(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.width(260.dp).padding(16.dp)) {
                val box = Modifier.fillMaxWidth().aspectRatio(COVER_ASPECT)
                CoverImage(game.coverPath, game.title, 240.dp, box) { CoverLetter(game.title, box) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
            }
            LazyColumn(Modifier.weight(1f)) {
                item { NoteText(CoverTexts.state(game, options)) }
                if (scrapeRunning && options.screenScraper) item { NoteText(CoverTexts.SCRAPE_RUNNING) }
                items(rows, key = { it.name }) { row ->
                    val focus = if (row == rows.first()) Modifier.focusRequester(first) else Modifier
                    LinkRow(row.label, focus) { if (!busy) actions[row]?.invoke() }
                }
            }
        }
    }
}

/** Search ScreenScraper by name and pick a game; A on a result downloads its box. */
@Composable
fun CoverSearchDialog(
    state: CoverSearch,
    label: (SsGame) -> String,
    onSearch: (String) -> Unit,
    onPick: (SsGame) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf(state.query) }
    ControllerDialog(
        title = "Search ScreenScraper",
        confirm = DialogButton(if (state.busy) "Searching…" else "Search") { onSearch(query.trim()) },
        dismiss = DialogButton("Close", onDismiss),
        onDismiss = onDismiss
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                query,
                { query = it },
                label = { Text("Game name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            SearchResults(state, label, onPick)
        }
    }
}

@Composable
private fun SearchResults(state: CoverSearch, label: (SsGame) -> String, onPick: (SsGame) -> Unit) {
    val results = state.results
    when {
        state.busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
        state.error != null -> Text(state.error, color = MaterialTheme.colorScheme.error)
        results == null -> Unit
        results.isEmpty() -> Text(CoverTexts.NO_RESULTS, style = MaterialTheme.typography.bodyLarge)
        else -> Box(Modifier.heightIn(max = 200.dp), contentAlignment = Alignment.TopStart) {
            LazyColumn {
                items(results, key = { it.id }) { game -> LinkRow(label(game)) { onPick(game) } }
            }
        }
    }
}
