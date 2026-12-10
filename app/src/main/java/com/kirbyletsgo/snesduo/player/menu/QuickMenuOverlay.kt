package com.kirbyletsgo.snesduo.player.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kirbyletsgo.snesduo.achievements.RaImages
import com.kirbyletsgo.snesduo.ui.achievements.AchievementMenuRow
import com.kirbyletsgo.snesduo.ui.achievements.AchievementsHeader

private const val SCRIM_ALPHA = 0.6f

/**
 * Draws [state] over the paused game. Keys are handled by PlayerActivity (this lives in the player's own window, not
 * a dialog, so they keep reaching it); rows can also be tapped. [note] is a line under the title ([MenuLabels.note]).
 */
@Composable
fun QuickMenuOverlay(
    state: QuickMenuState,
    label: (MenuItem) -> String,
    onTap: (Int) -> Unit,
    note: String? = null,
    ra: RaMenu? = null,
    images: RaImages? = null
) {
    val list = rememberLazyListState()
    LaunchedEffect(state.page, state.selected) { list.animateScrollToItem(state.selected) }
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = SCRIM_ALPHA)),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 6.dp,
            modifier = Modifier.padding(24.dp).widthIn(max = 440.dp)
        ) {
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    MenuLabels.title(state.page),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                )
                note?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp)
                    )
                }
                if (state.page == MenuPage.ACHIEVEMENTS && ra != null) AchievementsHeader(ra.summary, ra.presence)
                LazyColumn(state = list) {
                    itemsIndexed(state.items) { index, item ->
                        val selected = index == state.selected
                        if (item is MenuItem.Achievement) {
                            AchievementMenuRow(item.row, selected, images) { onTap(index) }
                        } else {
                            MenuRow(label(item), selected) { onTap(index) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = if (selected) colors.onPrimaryContainer else colors.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp)
    )
}
