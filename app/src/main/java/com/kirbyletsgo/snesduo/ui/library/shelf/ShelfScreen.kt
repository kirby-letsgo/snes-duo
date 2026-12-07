package com.kirbyletsgo.snesduo.ui.library.shelf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.packs.PackChoiceRow
import com.kirbyletsgo.snesduo.ui.ButtonHint
import com.kirbyletsgo.snesduo.ui.FocusRingWidth
import com.kirbyletsgo.snesduo.ui.companion.DELETE_PACK_NOTE
import com.kirbyletsgo.snesduo.ui.companion.IMPORT_PACK_LABEL
import com.kirbyletsgo.snesduo.ui.library.LibraryItem
import com.kirbyletsgo.snesduo.ui.settings.SectionHeader
import kotlinx.coroutines.flow.first

/** Content width from which the panel uses the larger cover (the RP Duo's 640 dp screen; not the Thor's ~472). */
private val WideLayout = 560.dp

/** SNES boxes are landscape; 4:3 suits both the US and the PAL/JP covers Plan 7 will show. */
private const val COVER_ASPECT = 4f / 3f

/** What taps on the shelf do: the pack line, a chooser line, a line's Delete, the confirm box's buttons. */
class ShelfActions(
    val onPackStatus: () -> Unit,
    val onChoiceTap: (Int) -> Unit = {},
    val onDeleteTap: (Int) -> Unit = {},
    val onConfirmTap: (delete: Boolean) -> Unit = {}
)

/**
 * The second screen: a small clock line in the top corner over the selected game's panel, or over the pack [chooser]
 * while it's open. Laid out for 640×480 dp (RP Duo) down to about 472×411 dp (Thor); every text is 14sp or larger.
 * Nothing here takes focus (the window can't): the controller's position is drawn as a highlight.
 */
@Composable
fun ShelfScreen(
    selection: LibraryItem?,
    details: ShelfDetails?,
    clock: ShelfClock,
    actions: ShelfActions,
    chooser: ChooserState? = null
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(
                ShelfTexts.clockLine(clock),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.End)
            )
            Spacer(Modifier.height(8.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (chooser != null) {
                    ChooserPanel(chooser, actions)
                } else {
                    GamePanel(selection, details, clock, actions.onPackStatus)
                }
            }
        }
    }
}

@Composable
private fun GamePanel(selection: LibraryItem?, details: ShelfDetails?, clock: ShelfClock, onPackStatus: () -> Unit) {
    when (selection) {
        null -> Message(ShelfTexts.NO_SELECTION_TITLE, ShelfTexts.NO_SELECTION_TEXT)
        is LibraryItem.Unreadable -> Message(selection.title, ShelfTexts.UNREADABLE_TEXT)
        is LibraryItem.Game -> GameDetails(selection, details, clock, onPackStatus)
    }
}

@Composable
private fun Message(title: String, text: String) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun GameDetails(item: LibraryItem.Game, details: ShelfDetails?, clock: ShelfClock, onPackStatus: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val coverWidth = if (maxWidth >= WideLayout) 200.dp else 150.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                CoverSlot(item.title, Modifier.width(coverWidth).aspectRatio(COVER_ASPECT))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        item.subtitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(16.dp))
                    if (details != null) {
                        Fact("Battery save", ShelfTexts.battery(item.game, details.batterySavedAt, clock))
                        Spacer(Modifier.height(12.dp))
                        Fact("Save state", ShelfTexts.state(details.newestState, clock))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            PackStatusRow(details?.pack, onPackStatus)
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Where the cover art goes (Plan 7 fills it from GameEntity.coverPath); until then the title's first letter. */
@Composable
private fun CoverSlot(title: String, modifier: Modifier) {
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                title.trim().take(1).uppercase().ifEmpty { "?" },
                style = MaterialTheme.typography.displayMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** The companion-pack line; a tap changes the pack (X does the same from the controller). */
@Composable
private fun PackStatusRow(status: PackStatus?, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                ShelfTexts.pack(status),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(12.dp))
            ButtonHint("X", "Change")
        }
    }
}

private const val SCRIM_ALPHA = 0.6f

@Composable
private fun ChooserPanel(state: ChooserState, actions: ShelfActions) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Text(
                "Companion pack · ${state.title}",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val items = state.items
                if (items == null) {
                    Text(
                        "Loading…",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    ChooserList(state, items, actions)
                }
            }
            state.message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(8.dp))
            if (state.confirmDelete == null) ChooserHints(state)
        }
        state.confirmDelete?.let { ConfirmDelete(it, state.deleteHighlighted, actions.onConfirmTap) }
    }
}

@Composable
private fun ChooserList(state: ChooserState, items: List<ChooserItem>, actions: ShelfActions) {
    val list = rememberLazyListState()
    LaunchedEffect(state.highlight) {
        // The first run comes before the list's first layout: wait for it, or every line looks off screen.
        snapshotFlow { list.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
        list.keepVisible(state.highlight)
    }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
        itemsIndexed(items) { index, item ->
            val section = (item as? ChooserItem.Choice)?.row?.section
            val previous = (items.getOrNull(index - 1) as? ChooserItem.Choice)?.row?.section
            Column {
                if (section != null && section != previous) SectionHeader(section)
                ChooserLine(
                    item,
                    highlighted = index == state.highlight,
                    selected = item is ChooserItem.Choice && item.row.value == state.selected,
                    onTap = { actions.onChoiceTap(index) },
                    onDelete = { actions.onDeleteTap(index) }
                )
            }
        }
    }
}

/** Scrolls the least needed to show line [index] whole. */
private suspend fun LazyListState.keepVisible(index: Int) {
    val info = layoutInfo
    val line = info.visibleItemsInfo.firstOrNull { it.index == index }
    when {
        line == null -> scrollToItem(
            if (index < firstVisibleItemIndex) index else (index - info.visibleItemsInfo.size + 2).coerceAtLeast(0)
        )
        line.offset < info.viewportStartOffset -> scrollBy((line.offset - info.viewportStartOffset).toFloat())
        line.offset + line.size > info.viewportEndOffset ->
            scrollBy((line.offset + line.size - info.viewportEndOffset).toFloat())
    }
}

@Composable
private fun ChooserLine(
    item: ChooserItem,
    highlighted: Boolean,
    selected: Boolean,
    onTap: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onTap,
        shape = MaterialTheme.shapes.small,
        color = if (highlighted) colors.surfaceContainerHighest else colors.background,
        border = if (highlighted) BorderStroke(FocusRingWidth, colors.onSurface) else null,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            when (item) {
                is ChooserItem.Choice -> {
                    RadioButton(selected = selected, onClick = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        item.row.label,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (item.row.deletable) TextButton(onClick = onDelete) { Text("Delete") }
                }
                ChooserItem.Import -> Column(Modifier.weight(1f)) {
                    Text(IMPORT_PACK_LABEL, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Opens on the main screen",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** The chooser's button hints, drawn with ButtonHint like the library's A/Y/X hints. */
@Composable
private fun ChooserHints(state: ChooserState) {
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        ButtonHint("A", "Use")
        ButtonHint("B", "Back")
        if ((state.highlighted as? ChooserItem.Choice)?.row?.deletable == true) ButtonHint("Y", "Delete")
    }
}

/** "Delete …?" over the chooser. Cancel is highlighted first; a tap outside the box cancels. */
@Composable
private fun ConfirmDelete(row: PackChoiceRow, deleteHighlighted: Boolean, onChoose: (Boolean) -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                onChoose(false)
            },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.padding(16.dp)
        ) {
            Column(Modifier.padding(24.dp)) {
                Text("Delete ${row.label}?", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                Text(DELETE_PACK_NOTE, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    ConfirmButton("Cancel", highlighted = !deleteHighlighted) { onChoose(false) }
                    ConfirmButton("Delete", highlighted = deleteHighlighted) { onChoose(true) }
                }
            }
        }
    }
}

@Composable
private fun ConfirmButton(text: String, highlighted: Boolean, onClick: () -> Unit) {
    val ring = if (highlighted) {
        Modifier.border(FocusRingWidth, MaterialTheme.colorScheme.onSurface, ButtonDefaults.shape)
    } else {
        Modifier
    }
    TextButton(onClick = onClick, modifier = ring) { Text(text) }
}
