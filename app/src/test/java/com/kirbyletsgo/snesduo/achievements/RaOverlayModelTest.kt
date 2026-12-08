package com.kirbyletsgo.snesduo.achievements

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RaOverlayModelTest {
    private val model = RaOverlayModel()
    private val popup get() = model.state.value.popup
    private val indicators get() = model.state.value.indicators

    @Test fun `popups show one at a time, in order`() {
        model.show("A")
        model.show("B")
        assertEquals("A", popup!!.title)
        model.dismiss(popup!!.id + 100) // not the one on screen: nothing changes
        assertEquals("A", popup!!.title)
        model.dismiss(popup!!.id)
        assertEquals("B", popup!!.title)
        model.dismiss(popup!!.id)
        assertNull(popup)
    }

    @Test fun `the queue is bounded`() {
        repeat(20) { model.show("P$it") }
        repeat(RaOverlayModel.MAX_QUEUED) { model.dismiss(popup!!.id) }
        assertNull(popup)
    }

    @Test fun `an unlock pops up with its badge and points`() {
        model.apply(RaEvent.Unlocked(5501, "Press A", "Hold A", 5, "https://b/1.png"))
        assertEquals("Press A", popup!!.title)
        assertEquals("Hold A · 5 points", popup!!.text)
        assertEquals("https://b/1.png", popup!!.badgeUrl)
        assertEquals(RaOverlayModel.POPUP_MS, popup!!.durationMs)
    }

    @Test fun `indicators come and go`() {
        model.apply(RaEvent.Challenge(1, true, "u1"))
        model.apply(RaEvent.Challenge(2, true, "u2"))
        model.apply(RaEvent.Challenge(1, false, null))
        assertEquals(listOf(RaBadge(2, "u2")), indicators.challenges)
        model.apply(RaEvent.Progress(9, "T", "3/10", "u"))
        assertEquals(RaProgress(9, "3/10", "u"), indicators.progress)
        model.apply(RaEvent.ProgressHidden)
        assertNull(indicators.progress)
        assertNull(popup) // indicators never pop up
    }
}
