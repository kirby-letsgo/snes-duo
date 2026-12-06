package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.PackStyles
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowDisplayManager

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CompanionWindowsTest {
    private val game: ActivityController<Activity> = Robolectric.buildActivity(Activity::class.java).setup()
    private val controller = CompanionController(PackStyles.builtInFrom(""))
    private val input = CompanionInput(onKey = { false }, onMotion = { false }, onBecameTop = {})
    private val available = mutableListOf<Boolean>()
    private val windows = CompanionWindows(game.get(), controller, input, onAvailable = { available += it })

    @After fun tearDown() = windows.close()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun presentation(): CompanionPresentation? =
        ShadowDialog.getShownDialogs().filterIsInstance<CompanionPresentation>().lastOrNull { it.isShowing }

    @Test fun `one display means no companion`() {
        assertFalse(windows.open())
        assertTrue(available.isEmpty())
        assertNull(presentation())
    }

    @Test fun `a second display gets a presentation`() {
        val id = ShadowDisplayManager.addDisplay("w480dp-h640dp")
        assertTrue(windows.open())
        idle()
        val p = presentation()!!
        assertEquals(id, p.display.displayId)
        assertEquals(listOf(true), available)
        assertTrue(windows.isShowing)
    }

    @Test fun `removing its display tears the presentation down`() {
        val id = ShadowDisplayManager.addDisplay("w480dp-h640dp")
        windows.open()
        idle()
        val p = presentation()!!
        ShadowDisplayManager.removeDisplay(id)
        idle()
        assertFalse(p.isShowing)
        assertTrue(p.isEnded)
        assertEquals(listOf(true, false), available)
        assertFalse(windows.isShowing)
    }

    @Test fun `a display added later opens the companion`() {
        windows.open()
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        idle()
        assertNotNull(presentation())
        assertEquals(listOf(true), available)
    }

    @Test fun `stop hides the presentation and start shows the same one again`() {
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        windows.open()
        idle()
        val p = presentation()!!
        windows.onStop()
        assertTrue(p.hiddenByUs)
        assertEquals(View.GONE, p.window!!.decorView.visibility)
        windows.onStart()
        idle()
        assertFalse(p.hiddenByUs)
        assertTrue(p.isShowing)
        assertEquals(View.VISIBLE, p.window!!.decorView.visibility)
        assertEquals(listOf(true), available)
    }

    @Test fun `a display removed while stopped is not shown again on start`() {
        val id = ShadowDisplayManager.addDisplay("w480dp-h640dp")
        windows.open()
        idle()
        val p = presentation()!!
        windows.onStop()
        ShadowDisplayManager.removeDisplay(id)
        idle()
        windows.onStart()
        idle()
        assertFalse(p.isShowing)
        assertFalse(windows.isShowing)
        assertEquals(listOf(true, false), available)
    }

    @Test fun `close unregisters the display listener`() {
        windows.open()
        windows.close()
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        idle()
        assertNull(presentation())
        assertTrue(available.isEmpty())
    }

    @Test fun `close dismisses the presentation and clears its text hook`() {
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        windows.open()
        idle()
        val p = presentation()!!
        windows.close()
        assertFalse(p.isShowing)
        assertTrue(p.isEnded)
        assertEquals(listOf(true, false), available)
        // The hook was reset to a no-op, so a later text focus change doesn't reach the dead window.
        controller.onTextFocus(true)
    }

    @Test fun `no re-check runs once the game is finishing`() {
        windows.open()
        game.get().finish()
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        idle()
        assertNull(presentation())
    }

    @Test fun `a window going away leaves a newer window's text hook alone`() {
        val id = ShadowDisplayManager.addDisplay("w480dp-h640dp")
        val display = game.get().getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(id)
        val older = CompanionPresentation(game.get(), display, controller, input).apply { show() }
        val newer = CompanionPresentation(game.get(), display, controller, input).apply { show() }
        val newerHook = controller.onTextFocus
        older.dismiss()
        assertSame(newerHook, controller.onTextFocus)
        newer.dismiss()
        assertNotSame(newerHook, controller.onTextFocus)
    }
}
