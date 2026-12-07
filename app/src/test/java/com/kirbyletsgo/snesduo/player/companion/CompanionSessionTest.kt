package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.app.Application
import android.os.Looper
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.runtime.CartMap
import com.kirbyletsgo.snesduo.companion.runtime.PackScriptHost
import com.kirbyletsgo.snesduo.companion.runtime.ScriptResult
import com.kirbyletsgo.snesduo.packs.CompanionGame
import com.kirbyletsgo.snesduo.packs.PackLibrary
import java.io.File
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CompanionSessionTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeHost : PackScriptHost {
        val log = mutableListOf<String>()

        override fun load(source: ByteArray, packDir: File, cartMap: CartMap, store: Map<String, Any?>): String? {
            log += "load:${source.size}:$cartMap"
            return null
        }

        override fun setUi(ui: Map<String, Any?>): String? = null

        override fun update(frame: Long): ScriptResult {
            log += "update:$frame"
            return ScriptResult.Ok("""{"frame":$frame}""")
        }

        override fun action(name: String, args: List<Any?>, denyReason: String?) = ScriptResult.Ok(null)

        override fun takeStore(): String? = null

        override fun unload() {
            log += "unload"
        }
    }

    private val game = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Like lifecycleScope but resuming through the looper, so a test can cancel between IO and the result. */
    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val host = FakeHost()
    private val library by lazy {
        val packs = File(tmp.root, "packs")
        File("../companion/src/test/fixtures/demo-pack").copyRecursively(File(packs, "snesduo-demo"))
        PackLibrary(packs, File(tmp.root, "data"), File(tmp.root, "cache"))
    }
    private val session by lazy {
        val input = CompanionInput(onKey = { false }, onMotion = { false }, onBecameTop = {})
        CompanionSession(game, scope, library, scope, input, fps = { 60.0 }, host = host, io = Dispatchers.Unconfined)
    }
    private val demo = CompanionGame(0xA8F458B5L, "Test", "TEST", CartMap.LOROM, null)

    @After fun close() {
        session.close()
        scope.cancel()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun frames(range: LongRange) = range.forEach { session.runtime.afterFrame(it) }

    @Test fun `one display runs no script and prepares no pack`() {
        session.start(demo)
        idle()
        frames(1L..30L)
        assertFalse(session.isShowing)
        assertTrue(host.log.isEmpty())
        assertTrue(session.controller.content is CompanionController.Content.Message)
    }

    @Test fun `with a second display the pack shows and its script feeds the screen`() {
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        session.start(demo)
        idle()
        assertTrue(session.isShowing)
        assertTrue(session.controller.content is CompanionController.Content.Pack)
        frames(1L..7L)
        val source = File("../companion/src/test/fixtures/demo-pack/main.lua").length()
        assertEquals(listOf("load:$source:LOROM", "update:1", "update:7"), host.log)
    }

    @Test fun `losing the display pauses the script without unloading it, a new one resumes it`() {
        val id = ShadowDisplayManager.addDisplay("w480dp-h640dp")
        session.start(demo)
        idle()
        frames(1L..1L)
        ShadowDisplayManager.removeDisplay(id)
        idle()
        assertFalse(session.isShowing)
        frames(2L..30L)
        assertEquals(listOf("update:1"), host.log.filter { it.startsWith("update") })
        assertFalse(host.log.contains("unload"))
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        idle()
        frames(31L..31L)
        assertEquals(listOf("update:1", "update:31"), host.log.filter { it.startsWith("update") })
        assertEquals(1, host.log.count { it.startsWith("load") })
    }

    @Test fun `a game without a pack shows the no-pack card and runs nothing`() {
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        session.start(demo.copy(crc32 = 1L))
        idle()
        frames(1L..10L)
        assertEquals(
            "No companion pack",
            (session.controller.content as CompanionController.Content.Message).title
        )
        assertTrue(host.log.isEmpty())
    }

    @Test fun `started in the background, it opens and prepares only once the game starts`() {
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        session.start(demo, started = false)
        idle()
        frames(1L..5L)
        assertFalse(session.isShowing)
        assertTrue(host.log.isEmpty())
        session.onStart()
        idle()
        frames(6L..6L)
        assertTrue(session.isShowing)
        assertEquals(1, host.log.count { it.startsWith("load") })
    }

    @Test fun `the pack copy stays while the script runs and is released once it shuts down`() {
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        session.start(demo)
        idle()
        frames(1L..1L)
        val copies = File(tmp.root, "cache/running")
        assertEquals(1, copies.list()!!.size)
        session.close() // the activity goes first; the emulation thread is still finishing the game
        library.sweep()
        assertEquals(1, copies.list()!!.size)
        session.runtime.shutdown() // the game unloads
        idle()
        library.sweep()
        assertEquals(0, copies.list()!!.size)
    }

    private fun copies() = File(tmp.root, "cache/running").list().orEmpty().size

    @Test fun `a game that never ran a frame releases its copy when the screen closes`() {
        // ROM load failure or core-lock timeout: GameSession.close never runs, so no shutdown comes.
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        session.start(demo)
        idle()
        assertEquals(1, copies())
        session.close()
        idle()
        library.sweep()
        assertEquals(0, copies())
        frames(1L..3L) // a late frame must not load the released copy
        assertTrue(host.log.isEmpty())
    }

    @Test fun `a prepare whose coroutine was cancelled still hands its copy over for release`() {
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        val queued = ArrayDeque<Runnable>()
        val held = CompanionSession(
            game,
            screenScope,
            library,
            appScope, // graph.writes outlives the screen
            CompanionInput(onKey = { false }, onMotion = { false }, onBecameTop = {}),
            fps = { 60.0 },
            host = host,
            io = Executor { queued.addLast(it) }.asCoroutineDispatcher()
        )
        held.start(demo)
        idle()
        while (queued.isNotEmpty()) queued.removeFirst().run() // the IO work finishes...
        screenScope.cancel() // ...but lifecycleScope is cancelled (before onDestroy) before the result is handled
        idle()
        assertEquals(1, copies())
        assertTrue(held.controller.content !is CompanionController.Content.Pack)
        held.close()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        library.sweep()
        assertEquals(0, copies())
    }

    @Test fun `a copy prepared after the screen closed is released at once`() {
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        val queued = ArrayDeque<Runnable>()
        val held = CompanionSession(
            game,
            screenScope,
            library,
            appScope, // graph.writes outlives the screen
            CompanionInput(onKey = { false }, onMotion = { false }, onBecameTop = {}),
            fps = { 60.0 },
            host = host,
            io = Executor { queued.addLast(it) }.asCoroutineDispatcher()
        )
        held.start(demo)
        idle()
        held.close()
        while (queued.isNotEmpty()) queued.removeFirst().run()
        idle()
        library.sweep()
        assertEquals(0, copies())
    }
}
