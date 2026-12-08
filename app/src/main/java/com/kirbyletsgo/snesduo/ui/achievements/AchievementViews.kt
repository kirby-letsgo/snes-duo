package com.kirbyletsgo.snesduo.ui.achievements

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kirbyletsgo.snesduo.achievements.AchievementRow
import com.kirbyletsgo.snesduo.achievements.AchievementTexts
import com.kirbyletsgo.snesduo.achievements.RaImages
import com.kirbyletsgo.snesduo.achievements.RaIndicators
import com.kirbyletsgo.snesduo.achievements.RaOverlayModel
import com.kirbyletsgo.snesduo.achievements.RaPopup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val CARD_ALPHA = 0.92f
private const val DIM_ALPHA = 0.35f

/**
 * RetroAchievements over the game: the current popup at the top centre (each stays for its duration, then the next
 * follows) and the indicators at the top right. Game screen only.
 */
@Composable
fun AchievementOverlay(model: RaOverlayModel, images: RaImages) {
    val state by model.state.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().padding(16.dp)) {
        state.popup?.let { popup ->
            LaunchedEffect(popup.id) {
                delay(popup.durationMs)
                model.dismiss(popup.id)
            }
            PopupCard(popup, images, Modifier.align(Alignment.TopCenter))
        }
        Indicators(state.indicators, images, Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun PopupCard(popup: RaPopup, images: RaImages, modifier: Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = CARD_ALPHA),
        modifier = modifier.widthIn(max = 420.dp)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (popup.badgeUrl != null) {
                BadgeImage(popup.badgeUrl, images, 48.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column {
                Text(popup.title, style = MaterialTheme.typography.titleMedium)
                popup.text?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun Indicators(indicators: RaIndicators, images: RaImages, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        indicators.progress?.let { progress ->
            Chip {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BadgeImage(progress.url, images, 32.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(progress.text, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        if (indicators.challenges.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                indicators.challenges.forEach { BadgeImage(it.url, images, 32.dp) }
            }
        }
    }
}

@Composable
private fun Chip(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = CARD_ALPHA)
    ) {
        Box(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) { content() }
    }
}

/** A badge from [images] (loaded off the main thread); an empty rounded square until then, or when there is none. */
@Composable
fun BadgeImage(url: String?, images: RaImages, size: Dp, dimmed: Boolean = false) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        val loaded = if (url == null) null else withContext(Dispatchers.IO) { images.load(url) }
        bitmap = loaded?.asImageBitmap()
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        bitmap?.let {
            val alpha = if (dimmed) DIM_ALPHA else 1f
            Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), alpha = alpha)
        }
    }
}

/** One achievement on the quick menu's Achievements page: badge (dimmed while locked), title and points, details. */
@Composable
fun AchievementMenuRow(row: AchievementRow, selected: Boolean, images: RaImages?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (images != null) {
            BadgeImage(row.badgeUrl, images, 40.dp, dimmed = !row.unlocked)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                AchievementTexts.titleLine(row),
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) colors.onPrimaryContainer else colors.onSurface
            )
            Text(
                AchievementTexts.detailLine(row),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
    }
}

/** The Achievements page's header: the counts and the rich presence line. */
@Composable
fun AchievementsHeader(summary: String, presence: String) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) {
        Text(summary, style = MaterialTheme.typography.bodyMedium)
        if (presence.isNotBlank()) {
            Text(
                presence,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
