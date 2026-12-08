package com.kirbyletsgo.snesduo.achievements

import org.junit.Assert.assertEquals
import org.junit.Test

class AchievementRowsTest {
    private val flat: Array<String?> = arrayOf(
        "5501", "5", "1", "Unlocked", "Press A", "Hold A", "", "100.0", "https://media.retroachievements.org/a.png",
        "5502", "10", "0", "Locked", "Press B", "Hold B", "3/10", "30.0", null,
        "bad", "1", "0", "Locked", "x", "x", "", "0", null,
        "5503", "1"
    )

    @Test fun `parses whole rows and skips broken ones`() {
        val rows = AchievementRows.parse(flat)
        assertEquals(2, rows.size)
        assertEquals(
            AchievementRow(
                5501, 5, true, "Unlocked", "Press A", "Hold A", "", 100f,
                "https://media.retroachievements.org/a.png"
            ),
            rows[0]
        )
        assertEquals(30f, rows[1].percent)
        assertEquals(null, rows[1].badgeUrl)
    }

    @Test fun `row texts`() {
        val rows = AchievementRows.parse(flat)
        assertEquals("Press A · 5 points", AchievementTexts.titleLine(rows[0]))
        assertEquals("Hold A · Unlocked", AchievementTexts.detailLine(rows[0]))
        assertEquals("Hold B · 3/10", AchievementTexts.detailLine(rows[1]))
    }
}
