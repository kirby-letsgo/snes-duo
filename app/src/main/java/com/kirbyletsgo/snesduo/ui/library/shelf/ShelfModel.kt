package com.kirbyletsgo.snesduo.ui.library.shelf

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kirbyletsgo.snesduo.ui.library.LibraryItem
import java.time.ZoneId
import java.util.Locale

/** What the second screen says about the selected game's companion pack. */
sealed interface PackStatus {
    /** Nothing chosen: the pack Automatic picks; [otherVersion] when it only matches the header title. */
    data class Automatic(val name: String, val otherVersion: Boolean = false) : PackStatus

    data class Chosen(val name: String) : PackStatus

    /** The player chose "No companion". */
    data object Off : PackStatus

    /** Automatic, and no installed pack fits. */
    data object NoneAvailable : PackStatus
}

/** The newest save-state slot and when it was saved (epoch millis). */
data class NewestState(val slot: Int, val savedAt: Long)

/** What the panel shows that takes file IO ([ShelfDetailsLoader]). Times are epoch millis. */
data class ShelfDetails(val batterySavedAt: Long?, val newestState: NewestState?, val pack: PackStatus)

/** The time-dependent inputs of the shelf's texts, passed in so tests and screenshots are stable. */
data class ShelfClock(
    val now: Long,
    val zone: ZoneId,
    val is24Hour: Boolean,
    val locale: Locale,
    val batteryPercent: Int?
)

/** The second screen's state: app-scoped, written by [LibraryShelf] on the main thread, read by every shelf window. */
@Stable
class ShelfUi {
    var selection: LibraryItem? by mutableStateOf(null)
    var details: ShelfDetails? by mutableStateOf(null)

    /** True while the library has no games to show (no folders, or none with games): the shelf says how to add one. */
    var emptyLibrary: Boolean by mutableStateOf(false)

    /** True while a shelf window is on the second screen: the library's taps then select first. */
    var onScreen: Boolean by mutableStateOf(false)

    /** The pack chooser while it's open on the second screen. */
    var chooser: ChooserState? by mutableStateOf(null)
}
