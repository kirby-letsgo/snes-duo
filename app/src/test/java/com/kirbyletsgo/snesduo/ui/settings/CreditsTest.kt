package com.kirbyletsgo.snesduo.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreditsTest {
    private val all = Credits.software + Credits.thanks + Credits.research

    @Test fun `names are unique`() {
        assertEquals(all.size, all.map { it.name }.toSet().size)
    }

    @Test fun `software has a license and a license file, thanks have neither`() {
        for (credit in Credits.software) {
            assertNotNull(credit.name, credit.license)
            assertNotNull(credit.name, credit.licenseFile)
        }
        for (credit in Credits.thanks + Credits.research) {
            assertNull(credit.name, credit.license)
            assertNull(credit.name, credit.licenseFile)
            assertNull(credit.name, credit.noticeFile)
        }
    }

    @Test fun `every address is https`() {
        for (credit in all) assertTrue(credit.url, credit.url.startsWith("https://"))
    }

    @Test fun `the spec's credits are all there`() {
        val names = all.map { it.name }
        val expected = listOf(
            "bsnes",
            "gba-duo",
            "rcheevos",
            "RetroAchievements",
            "Lua 5.4",
            "LZ4",
            "SPC_DSP and snes_ntsc",
            "ScreenScraper"
        )
        for (name in expected) {
            assertTrue(name, name in names)
        }
        assertTrue(Credits.research.size >= 10)
    }

    @Test fun `blank lines split paragraphs and line breaks inside one become spaces`() {
        assertEquals(listOf("one two", "three"), LicenseText.paragraphs("one\n  two\n\n \nthree\n"))
    }

    @Test fun `windows line endings and rules of dashes`() {
        assertEquals(listOf("a b", "c"), LicenseText.paragraphs("-----\r\na\r\nb\r\n-----\r\n\r\nc"))
    }

    @Test fun `an empty text has no paragraphs`() {
        assertEquals(emptyList<String>(), LicenseText.paragraphs("\n\n  \n"))
    }
}
