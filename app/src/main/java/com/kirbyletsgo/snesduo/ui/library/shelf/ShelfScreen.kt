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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.packs.PackChoiceRow
import com.kirbyletsgo.snesduo.ui.ButtonHint
import com.kirbyletsgo.snesduo.ui.FocusRingWidth
import com.kirbyletsgo.snesduo.ui.companion.DELETE_PACK_NOTE
import com.kirbyletsgo.snesduo.ui.companion.IMPORT_PACK_LABEL
import com.kirbyletsgo.snesduo.ui.cover.CoverImage
import com.kirbyletsgo.snesduo.ui.cover.CoverLetter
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
 * The second screen: a small clock line in the top corner over the selected game's panel or, while it's open, the
 * pack [chooser] with the clock in its hint row. Laid out for 640×480 dp (RP Duo) down to about 472×411 dp (Thor);
 * every text is 14sp or larger. Nothing here takes focus (the window can't): the controller's position is drawn as a
 * highlight.
 *
 * With no [selection], [emptyLibrary] says to add a ROM folder rather than pick a game. [packNote] replaces the pack
 * line with a plain note (in a game with no companion pack, where X belongs to the game).
 */
@Composable
fun ShelfScreen(
    selection: LibraryItem?,
    details: ShelfDetails?,
    clock: ShelfClock,
    actions: ShelfActions,
    chooser: ChooserState? = null,
    emptyLibrary: Boolean = false,
    packNote: String? = null
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (chooser != null) {
            ChooserScreen(chooser, clock, actions)
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = ScreenPaddingH, vertical = ScreenPaddingV)) {
                ClockLine(clock, Modifier.align(Alignment.End))
                Spacer(Modifier.height(8.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (selection) {
                        null -> Message(
                            ShelfTexts.NO_SELECTION_TITLE,
                            if (emptyLibrary) ShelfTexts.EMPTY_LIBRARY_TEXT else ShelfTexts.NO_SELECTION_TEXT
                        )
                        is LibraryItem.Unreadable -> Message(selection.title, ShelfTexts.UNREADABLE_TEXT)
                        is LibraryItem.Game -> GameDetails(selection, details, clock) {
                            when (packNote) {
                                null -> PackStatusRow(details?.pack, actions.onPackStatus)
                                else -> PackNote(packNote)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val ScreenPaddingH = 20.dp
private val ScreenPaddingV = 16.dp

/** [withDate] false: time and battery only, for the chooser's hint row, where a 472 dp screen has no room for more. */
@Composable
private fun ClockLine(clock: ShelfClock, modifier: Modifier = Modifier, withDate: Boolean = true) {
    Text(
        ShelfTexts.clockLine(clock, withDate),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = modifier
    )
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
private fun GameDetails(
    item: LibraryItem.Game,
    details: ShelfDetails?,
    clock: ShelfClock,
    packLine: @Composable () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val coverWidth = if (maxWidth >= WideLayout) 200.dp else 150.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                CoverSlot(item.title, item.game.coverPath, Modifier.width(coverWidth).aspectRatio(COVER_ASPECT))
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
            packLine()
        }
    }
}

/** A note in place of the pack line, in the same box but not tappable. */
@Composable
private fun PackNote(text: String) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The selected game's cover (Plan 7), or the title's first letter when it has none. */
@Composable
private fun CoverSlot(title: String, coverPath: String?, modifier: Modifier) {
    CoverImage(coverPath, title, 200.dp, modifier) { CoverLetter(title, modifier) }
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

/** Fades the list's bottom edge while there's more below. */
private val FadeHeight = 24.dp

/**
 * The chooser fills the screen above one hint row (which also carries the clock). The delete confirm box dims
 * everything above that row, edge to edge, and the row's hints change to its buttons: nothing moves underneath.
 */
@Composable
private fun ChooserScreen(state: ChooserState, clock: ShelfClock, actions: ShelfActions) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().padding(start = ScreenPaddingH, end = ScreenPaddingH, top = ScreenPaddingV)) {
                ChooserPanel(state, actions)
            }
            state.confirmDelete?.let { ConfirmDelete(it, state.deleteHighlighted, actions.onConfirmTap) }
        }
        ChooserHints(
            state,
            clock,
            Modifier.padding(start = ScreenPaddingH, end = ScreenPaddingH, top = 8.dp, bottom = ScreenPaddingV)
        )
    }
}

@Composable
private fun ColumnScope.ChooserPanel(state: ChooserState, actions: ShelfActions) {
    Text(
        "Companion pack · ${state.title}",
        style = MaterialTheme.typography.titleLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
    Spacer(Modifier.height(4.dp))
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
}

/** A LazyColumn entry: a section header, or chooser line [index]. */
private sealed interface ChooserEntry {
    data class Header(val text: String) : ChooserEntry

    data class Line(val index: Int, val item: ChooserItem) : ChooserEntry
}

/** The chooser's lines with each section's header as an entry of its own before its first line. */
private fun chooserEntries(items: List<ChooserItem>): List<ChooserEntry> = buildList {
    var section: String? = null
    items.forEachIndexed { index, item ->
        val next = (item as? ChooserItem.Choice)?.row?.section
        if (next != null && next != section) add(ChooserEntry.Header(next))
        section = next ?: section
        add(ChooserEntry.Line(index, item))
    }
}

@Composable
private fun ChooserList(state: ChooserState, items: List<ChooserItem>, actions: ShelfActions) {
    val list = rememberLazyListState()
    val entries = remember(items) { chooserEntries(items) }
    val fade = with(LocalDensity.current) { FadeHeight.roundToPx() }
    LaunchedEffect(state.highlight, entries) {
        val line = entries.indexOfFirst { it is ChooserEntry.Line && it.index == state.highlight }
        if (line < 0) return@LaunchedEffect
        // The section header above a section's first line comes along, so the line never shows without it.
        val first = if (entries.getOrNull(line - 1) is ChooserEntry.Header) line - 1 else line
        // The first run comes before the list's first layout: wait for it, or every line looks off screen.
        snapshotFlow { list.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
        list.keepVisible(first, line, bottomInset = if (line == entries.lastIndex) 0 else fade)
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, contentPadding = PaddingValues(bottom = 8.dp), modifier = Modifier.fillMaxSize()) {
            items(entries) { entry ->
                when (entry) {
                    is ChooserEntry.Header -> SectionHeader(entry.text)
                    is ChooserEntry.Line -> ChooserLine(
                        entry.item,
                        highlighted = entry.index == state.highlight,
                        selected = entry.item is ChooserItem.Choice && entry.item.row.value == state.selected,
                        onTap = { actions.onChoiceTap(entry.index) },
                        onDelete = { actions.onDeleteTap(entry.index) }
                    )
                }
            }
        }
        if (list.canScrollForward) {
            val background = MaterialTheme.colorScheme.background
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(FadeHeight)
                    .background(Brush.verticalGradient(listOf(background.copy(alpha = 0f), background)))
            )
        }
    }
}

/**
 * Scrolls the least needed to show the entries [first]..[last] whole, keeping [bottomInset] px at the bottom clear
 * (the fade). Entries off screen are first jumped to, then the deficit is scrolled.
 */
private suspend fun LazyListState.keepVisible(first: Int, last: Int, bottomInset: Int) {
    fun end(info: LazyListLayoutInfo) = info.viewportEndOffset - info.afterContentPadding - bottomInset
    val shown = layoutInfo.visibleItemsInfo.map { it.index }
    if (first !in shown || last !in shown) {
        if (first < firstVisibleItemIndex) {
            scrollToItem(first)
        } else {
            // The last entry at the top, then back so its bottom meets the visible end: it ends up at the bottom.
            scrollToItem(last)
            val info = layoutInfo
            val line = info.visibleItemsInfo.firstOrNull { it.index == last }
            if (line != null) scrollBy((line.offset + line.size - end(info)).toFloat())
        }
    }
    // Then the deficit, from where the list really is now (the jump may have been clamped at either end).
    val info = layoutInfo
    val top = info.visibleItemsInfo.firstOrNull { it.index == first }
    val bottom = info.visibleItemsInfo.firstOrNull { it.index == last }
    val end = end(info)
    when {
        top == null || bottom == null -> scrollToItem(first) // shouldn't happen: at least show the top
        top.offset < info.viewportStartOffset -> scrollBy((top.offset - info.viewportStartOffset).toFloat())
        bottom.offset + bottom.size > end -> scrollBy((bottom.offset + bottom.size - end).toFloat())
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
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            when (item) {
                is ChooserItem.Choice -> {
                    RadioButton(selected = selected, onClick = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        item.row.label,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(vertical = 8.dp)
                    )
                    if (item.row.deletable) {
                        TextButton(
                            onClick = onDelete,
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier.heightIn(min = 40.dp)
                        ) { Text("Delete") }
                    }
                }
                ChooserItem.Import -> Column(Modifier.weight(1f)) {
                    Text(IMPORT_PACK_LABEL, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Opens on the other screen",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * The chooser's button hints, drawn with ButtonHint like the library's A/Y/X hints, with the clock at the end. While
 * the delete confirm box is up they name its buttons.
 */
@Composable
private fun ChooserHints(state: ChooserState, clock: ShelfClock, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            if (state.confirmDelete != null) {
                ButtonHint("A", "OK")
                ButtonHint("B", "Cancel")
            } else {
                ButtonHint("A", "Use")
                ButtonHint("B", "Back")
                if ((state.highlighted as? ChooserItem.Choice)?.row?.deletable == true) ButtonHint("Y", "Delete")
            }
        }
        Spacer(Modifier.weight(1f).width(12.dp))
        ClockLine(clock, withDate = false)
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
