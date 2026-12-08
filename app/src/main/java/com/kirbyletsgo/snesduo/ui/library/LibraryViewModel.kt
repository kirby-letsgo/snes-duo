package com.kirbyletsgo.snesduo.ui.library

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.RomFolderEntity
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
    val onCover: (GameEntity) -> Unit = {}
)

data class LibraryUiState(
    val items: List<LibraryItem> = emptyList(),
    val folders: List<RomFolderEntity> = emptyList(),
    val scanning: Boolean = false,
    val loaded: Boolean = false
)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph
    private val dao = graph.database.library()
    private val scanning = MutableStateFlow(false)
    private val messageQueue = Channel<String>(Channel.BUFFERED)

    /** One-shot messages for the snackbar; the same text twice shows twice. */
    val messages: Flow<String> = messageQueue.receiveAsFlow()
    private var rescanRequested = false

    val state: StateFlow<LibraryUiState> = combine(
        dao.observeGames(),
        dao.observeErrors(),
        dao.observeFolders(),
        scanning
    ) { games, errors, folders, busy ->
        LibraryUiState(LibraryItems.build(games, errors), folders, busy, loaded = true)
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
                    LibraryItems.scanMessage(graph.scanner.scanAll())?.let(::showMessage)
                } while (rescanRequested)
            } finally {
                scanning.value = false
            }
        }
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
        viewModelScope.launch { graph.folders.remove(uri) }
    }

    fun showMessage(text: String) {
        messageQueue.trySend(text)
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
