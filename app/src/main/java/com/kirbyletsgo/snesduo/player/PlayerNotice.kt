package com.kirbyletsgo.snesduo.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** A short message over the game ("Saved to slot 2"); [id] tells two equal texts apart, so each shows in full. */
data class PlayerNotice(val id: Long, val text: String)

private const val NOTICE_MS = 2_000L
private const val NOTICE_ALPHA = 0.9f

/**
 * Draws [notice] near the bottom of the game's own screen, like a toast, and calls [onDone] once it has shown. Drawn in
 * the player's window, so on a two-screen device it always appears with the game (an app toast goes to the default
 * display).
 */
@Composable
fun PlayerNoticeView(notice: PlayerNotice, onDone: (PlayerNotice) -> Unit) {
    LaunchedEffect(notice.id) {
        delay(NOTICE_MS)
        onDone(notice)
    }
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.BottomCenter) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = NOTICE_ALPHA),
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            modifier = Modifier.widthIn(max = 480.dp)
        ) {
            Text(
                notice.text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
            )
        }
    }
}
