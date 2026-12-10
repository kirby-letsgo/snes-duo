package com.kirbyletsgo.snesduo.ui.library

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.RomFolderEntity
import com.kirbyletsgo.snesduo.library.scan.ScanSummary
import com.kirbyletsgo.snesduo.ui.cover.CoverTexts
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the library screens ask their activity to do. */
@Suppress("LongParameterList") // one callback per action; the last ones have defaults
class LibraryActions(
    val onPlay: (GameEntity) -> Unit,
    val onAddFolder: () -> Unit,
    val onRemoveFolder: (String) -> Unit,
    val onRescan: () -> Unit,
    val onGameSettings: (GameEntity) -> Unit,
    val onCompanionPack: (GameEntity) -> Unit,
    val onSettings: () -> Unit,

    /** The focused or tapped cartridge (the second screen shows it), or null when the library shows no games. */
    val onSelect: (LibraryItem?) -> Unit = {},

    /** The Folders page opened (the second-screen chooser closes). */
    val onFolders: () -> Unit = {},

    /** ⋮ › Cover: the game's cover page. */
    val onCover: (GameEntity) -> Unit = {},

    /** Whether the library has no games to show (the second screen then says to add a ROM folder). */
    val onLibraryEmpty: (Boolean) -> Unit = {}
)

data class LibraryUiState(
    val items: List<LibraryItem> = emptyList(),
    val folders: List<RomFolderEntity> = emptyList(),
    val scanning: Boolean = false,
    val loaded: Boolean = false,
    /** URIs of the folders the last scan couldn't open (the Folders page marks them). */
    val brokenFolders: Set<String> = emptySet()
)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph
    private val dao = graph.database.library()
    private val scanning = MutableStateFlow(false)
    private val broken = MutableStateFlow(emptySet<String>())
    private val messageQueue = Channel<String>(Channel.BUFFERED)

    /** One-shot messages for the snackbar; the same text twice shows twice. */
    val messages: Flow<String> = messageQueue.receiveAsFlow()
    private var rescanRequested = false

    val state: StateFlow<LibraryUiState> = combine(
        dao.observeGames(),
        dao.observeErrors(),
        dao.observeFolders(),
        scanning,
        broken
    ) { games, errors, folders, busy, unopened ->
        LibraryUiState(LibraryItems.build(games, errors), folders, busy, loaded = true, brokenFolders = unopened)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), LibraryUiState())

    init {
        rescan()
    }

    /** Scans all folders (only new or changed files are read). A request during a scan runs once more after it. */
    fun rescan() {
        if (scanning.value) {
            rescanRequested = true
            return
        }
        scanning.value = true
        viewModelScope.launch {
            try {
                do {
                    rescanRequested = false
                    report(graph.scanner.scanAll())
                } while (rescanRequested)
            } finally {
                scanning.value = false
            }
        }
    }

    private val offer = MutableStateFlow<Int?>(null)

    /** "Find cover art for N games?": N while the library asks (once ever), else null. */
    val coverOffer: StateFlow<Int?> = offer

    fun answerCoverOffer(find: Boolean) {
        offer.value = null
        if (find) {
            graph.libraryScrape.start()
            showMessage(CoverTexts.OFFER_STARTED)
        }
    }

    /**
     * Covers are only looked for when asked. After the first scan that adds games, and only if this setup can find
     * covers (ScreenScraper in this build, or an artwork folder), the library offers once; that it did is stored.
     */
    private suspend fun offerCovers(added: Int) {
        if (added <= 0 || offer.value != null) return
        val settings = graph.settings.current()
        if (settings.coverOfferShown || (!graph.hasScreenScraper && settings.artworkFolder == null)) return
        graph.settings.setCoverOfferShown()
        offer.value = added
    }

    private suspend fun report(summary: ScanSummary) {
        offerCovers(summary.added)
        broken.value = summary.unreachableFolders.toSet()
        val names = if (summary.unreachableFolders.isEmpty()) {
            emptyMap()
        } else {
            dao.folders().associate { it.uri to it.name }
        }
        LibraryItems.scanMessage(summary) { names[it] ?: it }?.let(::showMessage)
    }

    fun addFolder(uri: Uri) {
        viewModelScope.launch {
            try {
                graph.folders.add(uri)
                rescan()
            } catch (ignored: SecurityException) {
                showMessage("Couldn't keep access to that folder. Pick it again.")
            }
        }
    }

    fun removeFolder(uri: String) {
        broken.value -= uri
        viewModelScope.launch { graph.folders.remove(uri) }
    }

    fun showMessage(text: String) {
        messageQueue.trySend(text)
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
