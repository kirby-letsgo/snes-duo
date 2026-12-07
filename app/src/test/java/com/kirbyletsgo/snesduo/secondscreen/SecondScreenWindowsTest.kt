package com.kirbyletsgo.snesduo.secondscreen

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.Display
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowDisplayManager

/** The Presentation-only use (the library's shelf); the companion's use is covered by CompanionWindowsTest. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SecondScreenWindowsTest {
    class TestPresentation(context: Context, display: Display) : HostedPresentation(context, display) {
        @Composable
        override fun Content() {
            BasicText("window")
        }
    }

    private val owner = Robolectric.buildActivity(Activity::class.java).setup()
    private val available = mutableListOf<Boolean>()
    private val windows = SecondScreenWindows(
        owner.get(),
        SecondScreenWindows.Labels("Test", owner = "owner", window = "window"),
        newPresentation = { TestPresentation(owner.get(), it) },
        onAvailable = { available += it }
    )

    @After fun tearDown() = windows.close()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun shown(): TestPresentation? =
        ShadowDialog.getShownDialogs().filterIsInstance<TestPresentation>().lastOrNull { it.isShowing }

    @Test fun `an owner on a secondary display gets nothing without an activity fallback`() {
        val id = ShadowDisplayManager.addDisplay("w640dp-h480dp")
        windows.ownerDisplayForTest = id
        assertFalse(windows.open())
        idle()
        assertNull(shown())
        assertTrue(available.isEmpty())
    }

    @Test fun `an owner on the main display gets a presentation on the other one`() {
        val id = ShadowDisplayManager.addDisplay("w640dp-h480dp")
        assertTrue(windows.open())
        assertEquals(id, shown()!!.display.displayId)
        assertEquals(listOf(true), available)
    }

    @Test fun `close ends the window and a later open shows a fresh one`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        windows.open()
        val first = shown()!!
        assertTrue(windows.isOpen)
        windows.close()
        assertFalse(windows.isOpen)
        assertTrue(first.isEnded)
        assertNull(shown())
        assertTrue(windows.open())
        val second = shown()!!
        assertNotSame(first, second)
        assertEquals(listOf(true, false, true), available)
    }

    @Test fun `afterFirstFrame runs once - at once without a window, else by the timeout at the latest`() {
        var runs = 0
        windows.afterFirstFrame(500) { runs++ }
        assertEquals(1, runs)
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        windows.open()
        windows.afterFirstFrame(500) { runs++ }
        assertEquals(1, runs)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(2, runs)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(2, runs)
    }
}
