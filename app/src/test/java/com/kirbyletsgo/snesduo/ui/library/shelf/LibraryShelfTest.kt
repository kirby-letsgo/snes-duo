package com.kirbyletsgo.snesduo.ui.library.shelf

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.ui.library.LibraryItem
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowDisplayManager

/**
 * The shelf as the app runs it: registered for activity callbacks, hosted by our screens. Default SDK sandbox, like
 * CompanionWindowsTest (Presentations with Compose, no Compose rule).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LibraryShelfTest {
    class Library :
        Activity(),
        HostsShelf {
        override val drivesChooser = true
    }

    class Settings :
        Activity(),
        HostsShelf

    class Player : Activity()

    private class FakeData : ShelfData {
        val gates = HashMap<Long, CompletableDeferred<Unit>>()
        val loads = mutableListOf<Long>()

        fun detailsFor(crc: Long) = ShelfDetails(null, null, PackStatus.Chosen("Pack $crc"))

        override suspend fun details(game: GameEntity): ShelfDetails {
            loads += game.crc32
            gates[game.crc32]?.await()
            return detailsFor(game.crc32)
        }
    }

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val data = FakeData()
    private val opened = mutableListOf<Pair<Long, Boolean>>()
    private val shelf = LibraryShelf(
        data,
        CoroutineScope(Dispatchers.Main.immediate),
        openPackScreen = { _, game, startImport -> opened += game.crc32 to startImport },
        io = Dispatchers.Unconfined
    )

    @Before fun register() = app.registerActivityLifecycleCallbacks(shelf)

    @After fun unregister() {
        app.unregisterActivityLifecycleCallbacks(shelf)
        shelf.close()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Past the handoff timeout: Robolectric never commits frames, so the timeout ends each handoff here. */
    private fun afterHandoff() =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(LibraryShelf.HANDOFF_TIMEOUT_MS))

    private fun shown(): List<ShelfPresentation> =
        ShadowDialog.getShownDialogs().filterIsInstance<ShelfPresentation>().filter { it.isShowing }

    private fun library() = Robolectric.buildActivity(Library::class.java).setup()

    private fun game(crc: Long) = LibraryItem.Game(
        GameEntity(
            crc32 = crc, title = "Game $crc", headerTitle = "GAME", country = "USA", video = "NTSC",
            mapMode = "LOROM", chip = null, sramBytes = 0, battery = false, fileUri = "u$crc",
            fileName = "g$crc.sfc", folderUri = "f", sizeBytes = 1, lastModified = 0
        )
    )

    @Test fun `one display shows nothing and reads nothing`() {
        library()
        shelf.select(game(1))
        idle()
        assertTrue(shown().isEmpty())
        assertFalse(shelf.ui.onScreen)
        assertTrue(data.loads.isEmpty())
    }

    @Test fun `with a second display the shelf shows and follows the selection`() {
        val id = ShadowDisplayManager.addDisplay("w640dp-h480dp")
        library()
        assertEquals(id, shown().single().display.displayId)
        assertTrue(shelf.ui.onScreen)
        shelf.select(game(1))
        idle()
        assertEquals(data.detailsFor(1), shelf.ui.details)
        shelf.select(game(2))
        idle()
        assertEquals(data.detailsFor(2), shelf.ui.details)
        assertEquals(listOf(1L, 2L), data.loads)
    }

    @Test fun `a slow result for a game no longer selected is dropped`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        val slow = CompletableDeferred<Unit>()
        data.gates[1] = slow
        library()
        shelf.select(game(1))
        idle()
        assertNull(shelf.ui.details)
        shelf.select(game(2))
        idle()
        slow.complete(Unit)
        idle()
        assertEquals(game(2), shelf.ui.selection)
        assertEquals(data.detailsFor(2), shelf.ui.details)
    }

    @Test fun `opening another screen of ours keeps a shelf up all the way, and so does coming back`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        val lib = library()
        shelf.select(game(1))
        idle()
        val first = shown().single()
        lib.pause()
        val settings = Robolectric.buildActivity(Settings::class.java).setup()
        assertEquals(2, shown().size) // the new window is up before the old one goes: no launcher in between
        lib.stop()
        afterHandoff()
        val second = shown().single()
        assertNotSame(first, second)
        assertTrue(first.isEnded)
        assertEquals(game(1), shelf.ui.selection) // the same content on the new window
        assertTrue(shelf.ui.onScreen)
        settings.pause()
        lib.start().resume()
        assertEquals(2, shown().size)
        settings.stop().destroy() // a leaving window closes with its activity at the latest
        assertTrue(second.isEnded)
        assertEquals(1, shown().size)
        assertTrue(shelf.ui.onScreen)
    }

    @Test fun `going to the background hides the shelf and coming back shows the same window`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        val lib = library()
        val p = shown().single()
        lib.pause().stop()
        assertTrue(p.hiddenByUs)
        assertFalse(shelf.ui.onScreen)
        assertEquals(View.GONE, p.window!!.decorView.visibility)
        lib.start().resume()
        idle()
        assertTrue(shelf.ui.onScreen)
        assertFalse(p.hiddenByUs)
        assertTrue(p.isShowing)
        assertEquals(View.VISIBLE, p.window!!.decorView.visibility)
    }

    @Test fun `a game start closes the shelf at once, and it comes back when the session ends`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        val lib = library()
        val before = shown().single()
        shelf.setGameRunning(true)
        assertTrue(before.isEnded) // synchronous: gone before the player and its companion exist
        assertTrue(shown().isEmpty())
        assertFalse(shelf.ui.onScreen)
        Robolectric.buildActivity(Player::class.java).setup() // the player never hosts the shelf
        lib.pause().stop()
        lib.start().resume()
        idle()
        assertTrue(shown().isEmpty())
        shelf.setGameRunning(false)
        assertNotSame(before, shown().single())
    }

    @Test fun `while a game is being prepared the shelf stays closed through the old session's end`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        library()
        shelf.setGameRunning(true) // the old game
        shelf.setGameStarting(true) // the library stages the next one
        shelf.setGameRunning(false) // the old session ends
        idle()
        assertTrue(shown().isEmpty())
        shelf.setGameRunning(true) // the new session is reserved
        shelf.setGameStarting(false)
        assertTrue(shown().isEmpty())
        shelf.setGameRunning(false)
        assertEquals(1, shown().size)
    }

    @Test fun `a game preparation cancelled mid-stage brings the shelf back`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        library()
        val staging = CompletableDeferred<Unit>()
        val job = CoroutineScope(Dispatchers.Main.immediate).launch { shelf.whileGameStarts { staging.await() } }
        assertTrue(shown().isEmpty())
        job.cancel() // the library destroyed while the ROM stages
        idle()
        assertEquals(1, shown().size)
    }

    @Test fun `a preparation that hands the game to the player keeps the shelf closed`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        library()
        CoroutineScope(Dispatchers.Main.immediate).launch { shelf.whileGameStarts { shelf.setGameRunning(true) } }
        idle()
        assertTrue(shown().isEmpty())
        shelf.setGameRunning(false) // the session ends
        assertEquals(1, shown().size)
    }

    @Test fun `a failed preparation brings the shelf back`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        library()
        shelf.setGameStarting(true)
        assertTrue(shown().isEmpty())
        shelf.setGameStarting(false)
        assertEquals(1, shown().size)
        assertTrue(shelf.ui.onScreen)
    }

    @Test fun `removing its display tears the shelf down`() {
        val id = ShadowDisplayManager.addDisplay("w640dp-h480dp")
        library()
        val p = shown().single()
        ShadowDisplayManager.removeDisplay(id)
        idle()
        assertTrue(p.isEnded)
        assertTrue(shown().isEmpty())
        assertFalse(shelf.ui.onScreen)
    }

    @Test fun `a host's onDestroy closes its window`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        val lib = library()
        val p = shown().single()
        lib.pause().stop().destroy()
        assertTrue(p.isEnded)
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        idle()
        assertTrue(shown().isEmpty())
    }

    @Test fun `tapping the pack line opens the pack screen for the selected game`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        library()
        shelf.select(game(7))
        shelf.actions.onPackStatus()
        assertEquals(listOf(7L to false), opened)
    }
}
