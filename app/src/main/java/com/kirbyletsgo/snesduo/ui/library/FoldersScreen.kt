package com.kirbyletsgo.snesduo.ui.library

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.library.db.RomFolderEntity
import com.kirbyletsgo.snesduo.ui.NavButton

/** The ROM folders page. "Add folder" sits at the top and gets focus, so the D-pad never starts on a Remove. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersScreen(folders: List<RomFolderEntity>, onAdd: () -> Unit, onRemove: (String) -> Unit, onBack: () -> Unit) {
    val addFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { addFocus.requestFocus() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("ROM folders") },
                navigationIcon = { NavButton("Back", onBack) }
            )
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    "Removing a folder only removes its games from the library. Files and saves are kept.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
            item {
                NavButton(
                    "Add folder",
                    onAdd,
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(addFocus),
                    filled = true
                )
            }
            items(folders, key = { it.uri }) { folder ->
                ListItem(
                    headlineContent = {
                        Text(
                            folder.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingContent = { NavButton("Remove", { onRemove(folder.uri) }) }
                )
            }
        }
    }
}
