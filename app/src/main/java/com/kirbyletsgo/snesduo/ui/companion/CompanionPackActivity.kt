package com.kirbyletsgo.snesduo.ui.companion

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.graph
import com.kirbyletsgo.snesduo.packs.PackChoiceRow
import com.kirbyletsgo.snesduo.packs.PackChoiceRows
import com.kirbyletsgo.snesduo.secondscreen.rememberHasSecondScreen
import com.kirbyletsgo.snesduo.ui.ControllerDialog
import com.kirbyletsgo.snesduo.ui.ControllerNav
import com.kirbyletsgo.snesduo.ui.DialogButton
import com.kirbyletsgo.snesduo.ui.NavButton
import com.kirbyletsgo.snesduo.ui.library.shelf.HostsShelf
import com.kirbyletsgo.snesduo.ui.settings.LinkRow
import com.kirbyletsgo.snesduo.ui.settings.NEXT_LAUNCH_NOTE
import com.kirbyletsgo.snesduo.ui.settings.NoteText
import com.kirbyletsgo.snesduo.ui.settings.RadioRow
import com.kirbyletsgo.snesduo.ui.settings.SectionHeader
import com.kirbyletsgo.snesduo.ui.settings.SettingsScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The import entry, in this screen and in the second-screen chooser. */
internal const val IMPORT_PACK_LABEL = "Import pack (.zip)…"

/** On a device with one screen (the pack page still works, for a device with two later). */
internal const val ONE_SCREEN_NOTE =
    "Companion packs show on a second screen, and this device has only one. You can still pick a pack here."

/** What deleting a pack means, in this screen's dialog and the second-screen confirm box. */
internal const val DELETE_PACK_NOTE =
    "The pack is removed from SNES Duo. What it saved for your games stays, and comes back if you import " +
        "the pack again."

/**
 * ⋮ › Companion pack (or Y › Game settings › Companion pack): pick this game's pack (or none), import a pack `.zip`,
 * or delete an installed pack. Every pack-library call runs off the main thread.
 */
class CompanionPackActivity :
    ComponentActivity(),
    HostsShelf {
    private val snackbar = SnackbarHostState()
    private var refresh by mutableIntStateOf(0)
    private val pickZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) import(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!intent.hasExtra(EXTRA_CRC)) {
            finish()
            return
        }
        val crc = intent.getLongExtra(EXTRA_CRC, 0L)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val settings by graph.gameSettings.observe(crc).collectAsStateWithLifecycle(initialValue = null)
                var choices by remember { mutableStateOf<PackChoices?>(null) }
                LaunchedEffect(refresh) { choices = withContext(Dispatchers.IO) { loadChoices(crc) } }
                CompanionPackScreen(
                    title = title,
                    choices = choices,
                    packId = settings?.packId,
                    snackbar = snackbar,
                    actions = CompanionPackActions(
                        onSelect = { id -> graph.writes.launch { graph.gameSettings.setPackId(crc, id) } },
                        onImport = { pickZip.launch(ZIP_TYPES) },
                        onDelete = ::delete,
                        onBack = ::finish
                    ),
                    secondScreen = rememberHasSecondScreen()
                )
            }
        }
        // From the second-screen chooser's import line: straight to the file picker.
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_IMPORT, false)) pickZip.launch(ZIP_TYPES)
    }

    /** Off the main thread: the installed packs, grouped for this game. */
    private suspend fun loadChoices(crc: Long): PackChoices = runCatching {
        val header = graph.database.library().game(crc)?.headerTitle.orEmpty()
        graph.packs.choicesFor(crc, header)
    }.getOrDefault(PackChoices(emptyList(), emptyList(), emptyList()))

    private fun import(uri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { graph.packs.import { contentResolver.openInputStream(uri) } }
            }
            refresh++
            snackbar.showSnackbar(
                result.fold({ "Installed ${it.name} ${it.version}" }, { "Couldn't import: ${it.message}" })
            )
        }
    }

    private fun delete(row: PackChoiceRow) {
        val id = row.value ?: return
        lifecycleScope.launch {
            val deleted = withContext(Dispatchers.IO) { runCatching { graph.packs.delete(id) }.getOrDefault(false) }
            refresh++
            snackbar.showSnackbar(if (deleted) "Deleted ${row.label}" else "Couldn't delete ${row.label}")
        }
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        ControllerNav.dispatch(event) { super.dispatchKeyEvent(it) }

    companion object {
        private const val EXTRA_CRC = "crc32"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_IMPORT = "import"
        private val ZIP_TYPES = arrayOf("application/zip", "application/octet-stream")

        /** [startImport]: open the zip picker at once (the second-screen chooser's import line). */
        fun intent(context: Context, crc32: Long, title: String, startImport: Boolean = false): Intent =
            Intent(context, CompanionPackActivity::class.java)
                .putExtra(EXTRA_CRC, crc32)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_IMPORT, startImport)
    }
}

class CompanionPackActions(
    val onSelect: (String?) -> Unit,
    val onImport: () -> Unit,
    val onDelete: (PackChoiceRow) -> Unit,
    val onBack: () -> Unit
)

@Composable
fun CompanionPackScreen(
    title: String,
    choices: PackChoices?,
    packId: String?,
    snackbar: SnackbarHostState,
    actions: CompanionPackActions,
    secondScreen: Boolean = true
) {
    var confirmDelete by remember { mutableStateOf<PackChoiceRow?>(null) }
    SettingsScaffold("Companion pack · $title", actions.onBack, snackbar = snackbar) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            if (!secondScreen) item { NoteText(ONE_SCREEN_NOTE) }
            item { NoteText(NEXT_LAUNCH_NOTE) }
            item { LinkRow(IMPORT_PACK_LABEL, onClick = actions.onImport) }
            if (choices != null) {
                val rows = PackChoiceRows.build(choices)
                val selected = PackChoiceRows.selected(rows, packId)
                var section: String? = null
                rows.forEach { row ->
                    if (row.section != null && row.section != section) {
                        section = row.section
                        item { SectionHeader(row.section) }
                    }
                    item {
                        PackRow(row, selected = row.value == selected, onSelect = { actions.onSelect(row.value) }) {
                            confirmDelete = row
                        }
                    }
                }
            }
        }
    }
    confirmDelete?.let { row ->
        DeletePackDialog(
            row,
            onConfirm = {
                confirmDelete = null
                actions.onDelete(row)
            },
            onDismiss = { confirmDelete = null }
        )
    }
}

/** A pack's radio row, with a Delete button beside it (a sibling, so the D-pad reaches both) when it can go. */
@Composable
private fun PackRow(row: PackChoiceRow, selected: Boolean, onSelect: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { RadioRow(row.label, selected = selected, onClick = onSelect) }
        if (row.deletable) {
            NavButton("Delete", onDelete, Modifier.semantics { contentDescription = "Delete ${row.label}" })
        }
    }
}

/** "Cancel" has focus, so A-mashing never deletes a pack. */
@Composable
private fun DeletePackDialog(row: PackChoiceRow, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ControllerDialog(
        title = "Delete ${row.label}?",
        confirm = DialogButton("Delete", onConfirm),
        dismiss = DialogButton("Cancel", onDismiss),
        focusDismiss = true,
        onDismiss = onDismiss
    ) {
        Text(DELETE_PACK_NOTE, style = MaterialTheme.typography.bodyLarge)
    }
}
