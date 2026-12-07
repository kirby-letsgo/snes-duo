package com.kirbyletsgo.snesduo.ui.settings

import com.kirbyletsgo.snesduo.library.db.PackConsentEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class ConsentRowsTest {
    private val names = mapOf("a" to "Alpha", "b" to "Beta")
    private val prints = mapOf("a" to "f1", "b" to "new")

    private fun rows(vararg entities: PackConsentEntity) = ConsentRows.build(entities.toList(), names::get, prints::get)

    @Test fun `answers are labelled with the installed pack's name`() {
        assertEquals(
            listOf(
                ConsentRow("a", "Alpha: allowed — ask again"),
                ConsentRow("b", "Beta: not allowed — ask again")
            ),
            rows(PackConsentEntity(1, "a", "f1", true, 1), PackConsentEntity(1, "b", "new", false, 1))
        )
    }

    @Test fun `an answer for older pack files no longer counts and says so`() {
        assertEquals(
            listOf(ConsentRow("b", "Beta: allowed for an older version (you'll be asked again) — forget")),
            rows(PackConsentEntity(1, "b", "old", true, 1))
        )
    }

    @Test fun `a pack that isn't installed shows its id`() {
        assertEquals(
            listOf(ConsentRow("gone", "gone (not installed): allowed — forget")),
            rows(PackConsentEntity(1, "gone", "f", true, 1))
        )
    }
}
