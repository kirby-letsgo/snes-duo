package com.kirbyletsgo.snesduo.ui.library.shelf

import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.packs.PackChoiceRows
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ShelfTextsTest {
    private val now = ZonedDateTime.of(2026, 12, 7, 14, 32, 0, 0, ZoneOffset.UTC) // a Monday
    private val clock =
        ShelfClock(millis(now), ZoneOffset.UTC, is24Hour = true, locale = Locale.UK, batteryPercent = 87)

    private fun millis(t: ZonedDateTime) = t.toInstant().toEpochMilli()

    private fun game(battery: Boolean) = GameEntity(
        crc32 = 1, title = "Game", headerTitle = "GAME", country = "USA", video = "NTSC", mapMode = "LOROM",
        chip = null, sramBytes = if (battery) 8192 else 0, battery = battery, fileUri = "u", fileName = "g.sfc",
        folderUri = "f", sizeBytes = 1, lastModified = 0
    )

    @Test fun `the clock line shows time, date and battery`() {
        assertEquals("14:32  ·  Mon 7 Dec  ·  87%", ShelfTexts.clockLine(clock))
        assertEquals("14:32  ·  Mon 7 Dec", ShelfTexts.clockLine(clock.copy(batteryPercent = null)))
        assertEquals("14:32  ·  87%", ShelfTexts.clockLine(clock, withDate = false))
    }

    @Test fun `twelve-hour time follows the setting`() {
        assertEquals("2:32 PM", ShelfTexts.time(clock.now, clock.copy(is24Hour = false, locale = Locale.US)))
    }

    @Test fun `saved times say today, yesterday, a date, or a date with year`() {
        assertEquals("Today 09:05", ShelfTexts.savedAt(millis(now.withHour(9).withMinute(5)), clock))
        assertEquals("Yesterday 23:59", ShelfTexts.savedAt(millis(now.minusDays(1).withHour(23).withMinute(59)), clock))
        val march = now.withMonth(3).withDayOfMonth(3).withHour(18).withMinute(5)
        assertEquals("3 Mar 18:05", ShelfTexts.savedAt(millis(march), clock))
        assertEquals("3 Dec 2025", ShelfTexts.savedAt(millis(now.minusYears(1).withDayOfMonth(3)), clock))
    }

    @Test fun `pack status texts`() {
        assertEquals("Pack: …", ShelfTexts.pack(null))
        assertEquals("Pack: Automatic → Demo", ShelfTexts.pack(PackStatus.Automatic("Demo")))
        assertEquals(
            "Pack: Automatic → Demo (${PackChoiceRows.ANOTHER_VERSION})",
            ShelfTexts.pack(PackStatus.Automatic("Demo", otherVersion = true))
        )
        assertEquals("Pack: Demo", ShelfTexts.pack(PackStatus.Chosen("Demo")))
        assertEquals("Pack: None", ShelfTexts.pack(PackStatus.Off))
        assertEquals("Pack: No pack available", ShelfTexts.pack(PackStatus.NoneAvailable))
    }

    @Test fun `battery save and state lines`() {
        val today = millis(now.withHour(9).withMinute(5))
        assertEquals("Today 09:05", ShelfTexts.battery(game(battery = true), today, clock))
        assertEquals("None yet", ShelfTexts.battery(game(battery = true), null, clock))
        assertEquals("Not used by this game", ShelfTexts.battery(game(battery = false), null, clock))
        assertEquals("Slot 3 · Today 09:05", ShelfTexts.state(NewestState(3, today), clock))
        assertEquals("None", ShelfTexts.state(null, clock))
    }
}
