package com.kirbyletsgo.snesduo.ui.companion

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Default SDK sandbox (no Compose rule here; see CompanionPackScreenTest). Uses the real app graph. */
@RunWith(RobolectricTestRunner::class)
class CompanionPackActivityTest {
    private fun start(startImport: Boolean) = Robolectric.buildActivity(
        CompanionPackActivity::class.java,
        CompanionPackActivity.intent(ApplicationProvider.getApplicationContext(), 1L, "Game", startImport)
    ).setup()

    @Test fun `the import extra opens the zip picker at once`() {
        val controller = start(startImport = true)
        val picker = shadowOf(controller.get()).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.intent.action)
        controller.pause().stop().destroy()
    }

    @Test fun `without it the chooser opens without the picker`() {
        val controller = start(startImport = false)
        assertNull(shadowOf(controller.get()).nextStartedActivityForResult)
        controller.pause().stop().destroy()
    }
}
