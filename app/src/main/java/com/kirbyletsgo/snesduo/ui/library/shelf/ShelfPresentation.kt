package com.kirbyletsgo.snesduo.ui.library.shelf

import android.content.Context
import android.os.BatteryManager
import android.text.format.DateFormat
import android.view.Display
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.secondscreen.HostedPresentation
import com.kirbyletsgo.snesduo.ui.library.LibraryItem
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.delay

/** One host activity's shelf window: [ShelfScreen] over the app-scoped [ui], in the app's theme, with a live clock. */
class ShelfPresentation(
    context: Context,
    display: Display,
    private val ui: ShelfUi,
    private val actions: ShelfActions
) : HostedPresentation(context, display) {
    @Composable
    override fun Content() {
        MaterialTheme(colorScheme = darkColorScheme()) {
            ShelfScreen(ui.selection, ui.details, rememberShelfClock(), actions, ui.chooser, ui.emptyLibrary)
        }
    }
}

/**
 * The companion screen of a running [game] that has no pack: the shelf's panel (cover, title, save times, live clock
 * and battery), with a note on how to pick a pack where the pack line would be. [load] reads the save times (off the
 * main thread; null if they can't be read).
 */
@Composable
fun NoPackShelf(game: GameEntity, load: suspend () -> ShelfDetails?) {
    var details by remember { mutableStateOf<ShelfDetails?>(null) }
    LaunchedEffect(game.crc32) { details = load() }
    MaterialTheme(colorScheme = darkColorScheme()) {
        ShelfScreen(
            LibraryItem.Game(game),
            details,
            rememberShelfClock(),
            NO_TAPS,
            packNote = ShelfTexts.NO_PACK_IN_GAME
        )
    }
}

private val NO_TAPS = ShelfActions(onPackStatus = {})

/**
 * The time (to the minute) and battery level, read again on each minute while the window is shown; hiding the window
 * stops its lifecycle, and showing it again reads the clock at once.
 */
@Composable
private fun rememberShelfClock(): ShelfClock {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var clock by remember { mutableStateOf(readClock(context)) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                clock = readClock(context)
                delay(MINUTE_MS - clock.now % MINUTE_MS)
            }
        }
    }
    return clock
}

private fun readClock(context: Context) = ShelfClock(
    now = System.currentTimeMillis(),
    zone = ZoneId.systemDefault(),
    is24Hour = DateFormat.is24HourFormat(context),
    locale = Locale.getDefault(),
    batteryPercent = context.getSystemService(BatteryManager::class.java)
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        ?.takeIf { it in 1..100 }
)

private const val MINUTE_MS = 60_000L
