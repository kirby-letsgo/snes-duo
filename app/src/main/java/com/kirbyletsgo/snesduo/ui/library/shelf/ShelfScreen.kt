package com.kirbyletsgo.snesduo.ui.library.shelf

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.ui.ButtonHint
import com.kirbyletsgo.snesduo.ui.library.LibraryItem

/** Content width from which the panel uses the larger cover (the RP Duo's 640 dp screen; not the Thor's ~472). */
private val WideLayout = 560.dp

/** SNES boxes are landscape; 4:3 suits both the US and the PAL/JP covers Plan 7 will show. */
private const val COVER_ASPECT = 4f / 3f

/** What taps on the shelf do. */
class ShelfActions(val onPackStatus: () -> Unit)

/**
 * The library's second screen: a small clock line in the top corner over the selected game's panel. Laid out for
 * 640×480 dp (RP Duo) down to about 472×411 dp (Thor); every text is 14sp or larger. Nothing here takes focus (the
 * window can't); the pack line is a touch target.
 */
@Composable
fun ShelfScreen(selection: LibraryItem?, details: ShelfDetails?, clock: ShelfClock, actions: ShelfActions) {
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
                GamePanel(selection, details, clock, actions.onPackStatus)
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
