package com.kirbyletsgo.snesduo.ui.library.shelf

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.companion.PackManifest
import com.kirbyletsgo.snesduo.library.db.GameEntity
import com.kirbyletsgo.snesduo.packs.PACK_NONE
import com.kirbyletsgo.snesduo.ui.library.LibraryItem
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    /** PlayerActivity or CompanionActivity as the shelf sees them. */
    class GameScreen :
        Activity(),
        ShowsGame

    private class FakeData : ShelfData {
        val gates = HashMap<Long, CompletableDeferred<Unit>>()
        val loads = mutableListOf<Long>()
        val chosen = mutableListOf<Pair<Long, String?>>()
        val deleted = mutableListOf<String>()
        var packId: String? = null
        val demo = PackManifest.parse(
            """{"id":"demo","name":"Demo","version":"1.0","formatVersion":3,"match":{"crc32":["00000001"]}}"""
        )

        fun detailsFor(crc: Long) = ShelfDetails(null, null, PackStatus.Chosen("Pack $crc"))

        /** Blocking IO ignores cancellation: a gated read finishes even after the shelf gave up on it. */
        override suspend fun details(game: GameEntity): ShelfDetails {
            loads += game.crc32
            gates[game.crc32]?.let { gate -> withContext(NonCancellable) { gate.await() } }
            return detailsFor(game.crc32)
        }

        /** Items: 0 Automatic (Demo), 1 No companion, 2 Demo 1.0, 3 Import. */
        override suspend fun packSetup(game: GameEntity) =
            PackSetup(PackChoices(listOf(demo), emptyList(), emptyList()), packId)

        /** Held until completed, for the next choose only. */
        var chooseGate: CompletableDeferred<Unit>? = null
        var failChoose = false

        override suspend fun choose(crc32: Long, packId: String?) {
            chooseGate?.let { gate ->
                chooseGate = null
                gate.await()
            }
            check(!failChoose) { "disk full" }
            chosen += crc32 to packId
            this.packId = packId
        }

        override suspend fun delete(packId: String): Boolean {
            deleted += packId
            return true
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

    /**
     * Two things drop a stale read: the shelf cancels it, and a result for a game that's no longer selected is
     * ignored. The fake's read ignores cancellation, like blocking file IO, so the old game's read really finishes
     * after the new one's; with either mechanism removed this still passes, with both removed it fails.
     */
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
        assertEquals(data.detailsFor(2), shelf.ui.details)
        slow.complete(Unit) // game 1's read finishes now, after game 2's
        idle()
        assertEquals(listOf(1L, 2L), data.loads)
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

    /** Presses and releases [code]; true when the shelf took both events. */
    private fun press(code: Int): Boolean {
        val down = shelf.onKey(KeyEvent(KeyEvent.ACTION_DOWN, code))
        val up = shelf.onKey(KeyEvent(KeyEvent.ACTION_UP, code))
        idle()
        return down && up
    }

    private fun chooserOnTwoScreens() = run {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        val lib = library()
        shelf.select(game(1))
        assertTrue(shelf.openChooser(game(1).game))
        idle()
        lib
    }

    @Test fun `tapping the pack line over the library opens the chooser`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        library()
        shelf.select(game(7))
        shelf.actions.onPackStatus()
        idle()
        assertEquals(7L, shelf.ui.chooser?.crc32)
        assertTrue(opened.isEmpty())
        assertNotNull(shown().singleOrNull())
    }

    @Test fun `over another screen of ours the pack line opens the pack screen instead`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        val lib = library()
        shelf.select(game(7))
        lib.pause()
        Robolectric.buildActivity(Settings::class.java).setup()
        shelf.actions.onPackStatus()
        assertNull(shelf.ui.chooser)
        assertEquals(listOf(7L to false), opened)
    }

    @Test fun `the controller drives the chooser - A applies and stays, B goes back without reaching the library`() {
        chooserOnTwoScreens()
        assertEquals(4, shelf.ui.chooser!!.items!!.size)
        assertTrue(press(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(1, shelf.ui.chooser!!.highlight)
        assertTrue(press(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(listOf(1L to PACK_NONE), data.chosen)
        assertEquals(PACK_NONE, shelf.ui.chooser!!.selected) // still open
        assertTrue(press(KeyEvent.KEYCODE_BUTTON_B))
        assertNull(shelf.ui.chooser)
        assertFalse(press(KeyEvent.KEYCODE_DPAD_DOWN)) // closed: keys belong to the library again
    }

    @Test fun `delete asks first with Cancel highlighted`() {
        chooserOnTwoScreens()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_BUTTON_Y)
        assertEquals("demo", shelf.ui.chooser!!.confirmDelete?.value)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue(data.deleted.isEmpty())
        press(KeyEvent.KEYCODE_BUTTON_Y)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(listOf("demo"), data.deleted)
        assertEquals("Deleted Demo 1.0", shelf.ui.chooser!!.message)
    }

    @Test fun `import closes the chooser and opens the pack screen with the picker`() {
        chooserOnTwoScreens()
        repeat(3) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(listOf(1L to true), opened)
        assertNull(shelf.ui.chooser)
    }

    @Test fun `on one screen the chooser doesn't open and keys stay with the library`() {
        library()
        shelf.select(game(1))
        assertFalse(shelf.openChooser(game(1).game))
        assertFalse(press(KeyEvent.KEYCODE_DPAD_DOWN))
    }

    @Test fun `another game, a game start, the background or another screen closes the chooser`() {
        val lib = chooserOnTwoScreens()
        shelf.select(game(2))
        assertNull(shelf.ui.chooser)
        shelf.openChooser(game(2).game)
        shelf.setGameRunning(true)
        assertNull(shelf.ui.chooser)
        shelf.setGameRunning(false)
        assertTrue(shelf.openChooser(game(2).game))
        lib.pause().stop()
        assertNull(shelf.ui.chooser)
        lib.start().resume()
        assertTrue(shelf.openChooser(game(2).game))
        lib.pause()
        Robolectric.buildActivity(Settings::class.java).setup()
        assertNull(shelf.ui.chooser)
    }

    @Test fun `closeChooser closes it`() {
        chooserOnTwoScreens()
        shelf.closeChooser()
        assertNull(shelf.ui.chooser)
        assertFalse(press(KeyEvent.KEYCODE_DPAD_DOWN))
    }

    @Test fun `a host that gets no window of its own isn't on screen`() {
        val id = ShadowDisplayManager.addDisplay("w640dp-h480dp")
        shelf.ownerDisplayForTest = { if (it is Settings) id else null } // Settings opened on the second screen
        val lib = library()
        assertTrue(shelf.ui.onScreen)
        lib.pause()
        Robolectric.buildActivity(Settings::class.java).setup()
        assertFalse(shelf.ui.onScreen) // taps on the one visible screen play again
        assertTrue(shown().isEmpty())
    }

    @Test fun `a game screen that's open keeps the shelf closed even without a session`() {
        ShadowDisplayManager.addDisplay("w640dp-h480dp")
        library()
        assertEquals(1, shown().size)
        val player = Robolectric.buildActivity(GameScreen::class.java).setup() // e.g. a start that failed later
        assertTrue(shown().isEmpty())
        assertFalse(shelf.ui.onScreen)
        shelf.setGameRunning(false) // no session ever ran
        assertTrue(shown().isEmpty())
        player.pause().stop().destroy()
        assertEquals(1, shown().size)
        assertTrue(shelf.ui.onScreen)
    }

    @Test fun `quick A presses store their choices in order, even when the first write is slow`() {
        chooserOnTwoScreens()
        val slow = CompletableDeferred<Unit>()
        data.chooseGate = slow
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_BUTTON_A) // No companion: held up
        press(KeyEvent.KEYCODE_DPAD_UP)
        press(KeyEvent.KEYCODE_BUTTON_A) // Automatic: must wait for the first
        assertTrue(data.chosen.isEmpty())
        slow.complete(Unit)
        idle()
        assertEquals(listOf(1L to PACK_NONE, 1L to null), data.chosen)
        assertEquals(null, data.packId)
    }

    @Test fun `a choice that couldn't be stored puts the radio back on the stored one`() {
        chooserOnTwoScreens()
        data.failChoose = true
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_BUTTON_A)
        val chooser = shelf.ui.chooser!!
        assertNull(chooser.selected) // still automatic, as stored
        assertEquals("Couldn't save the choice", chooser.message)
    }

    @Test fun `a key held when the chooser closes is still swallowed on release`() {
        chooserOnTwoScreens()
        assertTrue(shelf.onKey(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A)))
        shelf.setGameRunning(true)
        assertNull(shelf.ui.chooser)
        assertTrue(shelf.onKey(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BUTTON_A)))
        assertTrue(data.chosen.isEmpty()) // the release didn't apply anything
    }
}
