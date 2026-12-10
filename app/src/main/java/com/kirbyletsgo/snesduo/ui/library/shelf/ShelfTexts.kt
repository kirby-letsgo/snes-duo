package com.kirbyletsgo.snesduo.ui.library.shelf

import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.packs.PackChoiceRows
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** The shelf's texts, pure. */
object ShelfTexts {
    const val NO_SELECTION_TITLE = "SNES Duo"
    const val NO_SELECTION_TEXT = "Pick a game on the other screen."
    const val EMPTY_LIBRARY_TEXT = "Add a ROM folder on the other screen."

    /** How to get a pack, on the companion screen of a running game without one. */
    const val NO_PACK_HINT = "To pick one: in the library, select this game and press X (or ⋮ › Companion pack)."

    /** The pack line's place on that screen. */
    const val NO_PACK_IN_GAME = "No companion pack. $NO_PACK_HINT"
    const val UNREADABLE_TEXT = "This file can't be played. Select it on the other screen to see why."

    fun pack(status: PackStatus?): String = when (status) {
        null -> "Pack: …"
        is PackStatus.Automatic -> {
            val note = if (status.otherVersion) " (${PackChoiceRows.ANOTHER_VERSION})" else ""
            "Pack: Automatic → ${status.name}$note"
        }
        is PackStatus.Chosen -> "Pack: ${status.name}"
        PackStatus.Off -> "Pack: None"
        PackStatus.NoneAvailable -> "Pack: No pack available"
    }

    /** The battery-save line: when it was last written, or why there's none. */
    fun battery(game: GameEntity, savedAt: Long?, clock: ShelfClock): String = when {
        savedAt != null -> savedAt(savedAt, clock)
        game.battery -> "None yet"
        else -> "Not used by this game"
    }

    fun state(newest: NewestState?, clock: ShelfClock): String =
        newest?.let { "Slot ${it.slot} · ${savedAt(it.savedAt, clock)}" } ?: "None"

    /** "14:32  ·  Mon 7 Dec  ·  87%" (battery left out when unknown). */
    fun clockLine(clock: ShelfClock, withDate: Boolean = true): String = listOfNotNull(
        time(clock.now, clock),
        date(clock).takeIf { withDate },
        clock.batteryPercent?.let { "$it%" }
    ).joinToString("  ·  ")

    fun time(at: Long, clock: ShelfClock): String =
        DateTimeFormatter.ofPattern(if (clock.is24Hour) "HH:mm" else "h:mm a", clock.locale).format(zoned(at, clock))

    fun date(clock: ShelfClock): String =
        DateTimeFormatter.ofPattern("EEE d MMM", clock.locale).format(zoned(clock.now, clock))

    /** "Today 14:32", "Yesterday 09:10", "3 Dec 18:05", or "3 Dec 2025" for another year. */
    fun savedAt(at: Long, clock: ShelfClock): String {
        val day = zoned(at, clock).toLocalDate()
        val today = zoned(clock.now, clock).toLocalDate()
        val time = time(at, clock)
        return when {
            day == today -> "Today $time"
            day == today.minusDays(1) -> "Yesterday $time"
            day.year == today.year -> "${DateTimeFormatter.ofPattern("d MMM", clock.locale).format(day)} $time"
            else -> DateTimeFormatter.ofPattern("d MMM yyyy", clock.locale).format(day)
        }
    }

    private fun zoned(at: Long, clock: ShelfClock): ZonedDateTime = Instant.ofEpochMilli(at).atZone(clock.zone)
}
