package com.kirbyletsgo.snesduo.ui.library

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.library.db.RomFolderEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the library screens ask their activity to do. */
class LibraryActions(
    val onPlay: (GameEntity) -> Unit,
    val onAddFolder: () -> Unit,
    val onRemoveFolder: (String) -> Unit,
    val onRescan: () -> Unit,
    val onDismissMessage: () -> Unit
)

data class LibraryUiState(
    val items: List<LibraryItem> = emptyList(),
    val folders: List<RomFolderEntity> = emptyList(),
    val scanning: Boolean = false,
    val loaded: Boolean = false,
    val message: String? = null
)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.graph
    private val dao = graph.database.library()
    private val scanning = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)
    private var rescanRequested = false

    val state: StateFlow<LibraryUiState> = combine(
        dao.observeGames(),
        dao.observeErrors(),
        dao.observeFolders(),
        scanning,
        message
    ) { games, errors, folders, busy, text ->
        LibraryUiState(LibraryItems.build(games, errors), folders, busy, loaded = true, message = text)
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
                    LibraryItems.scanMessage(graph.scanner.scanAll())?.let { message.value = it }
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
                message.value = "Couldn't keep access to that folder. Pick it again."
            }
        }
    }

    fun removeFolder(uri: String) {
        viewModelScope.launch { graph.folders.remove(uri) }
    }

    fun showMessage(text: String) {
        message.value = text
    }

    fun dismissMessage() {
        message.value = null
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
