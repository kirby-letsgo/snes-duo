package com.kirbyletsgo.snesduo.player.companion

import android.app.Activity
import android.app.Application
import android.os.Looper
import com.kirbyletsgo.snesduo.companion.CompanionController
import com.kirbyletsgo.snesduo.companion.runtime.CartMap
import com.kirbyletsgo.snesduo.companion.runtime.CompanionRuntime
import com.kirbyletsgo.snesduo.companion.runtime.PackScriptHost
import com.kirbyletsgo.snesduo.companion.runtime.ScriptResult
import com.kirbyletsgo.snesduo.companion.runtime.WritePolicy
import com.kirbyletsgo.snesduo.packs.CompanionGame
import com.kirbyletsgo.snesduo.packs.PackLibrary
import com.kirbyletsgo.snesduo.settings.ConsentStore
import com.kirbyletsgo.snesduo.settings.FakeConsentDao
import java.io.File
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

        override fun action(name: String, args: List<Any?>, denyReason: String?): ScriptResult {
            log += "action:$name:$denyReason"
            return ScriptResult.Ok(null)
        }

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

    private val dao = FakeConsentDao()
    private val setting = MutableStateFlow(true)
    private val hardcore = MutableStateFlow(false)
    private val asked = mutableListOf<ConsentRequest>()
    private val consenting by lazy {
        CompanionSession(
            game,
            screenScope, // resumes through the looper, like the emulation thread seeing a change before the flows do
            library,
            scope,
            CompanionInput(onKey = { false }, onMotion = { false }, onBecameTop = {}),
            fps = { 60.0 },
            consent = ConsentSources(setting, ConsentStore(dao) { 5L }, hardcore) { asked += it },
            host = host,
            io = Dispatchers.Unconfined
        )
    }
    private var usedConsenting = false

    @After fun close() {
        session.close()
        if (usedConsenting) consenting.close()
        scope.cancel()
    }

    /** The demo pack running in [consenting] on [g], past its first frame. */
    private fun startConsenting(g: CompanionGame = demo): CompanionSession {
        usedConsenting = true
        ShadowDisplayManager.addDisplay("w480dp-h640dp")
        consenting.start(g)
        idle()
        consenting.runtime.afterFrame(1)
        idle()
        return consenting
    }

    private fun actions() = host.log.filter { it.startsWith("action:") }

    @Test fun `a tap that may write waits for the answer, which is stored for the running copy`() {
        val s = startConsenting()
        s.runtime.call("poke", listOf(1L))
        s.runtime.afterFrame(2)
        idle()
        assertTrue(actions().isEmpty())
        val request = asked.single()
        assertEquals("SNES Duo demo", request.packName)
        assertEquals("Test", request.gameTitle)
        assertNull(request.warning) // made for this exact game
        assertTrue(request.remembered)
        request.answer(ConsentAnswer.ALLOW)
        idle()
        s.runtime.afterFrame(3)
        assertEquals(listOf("action:poke:null"), actions())
        val copy = File(tmp.root, "cache/running").listFiles()!!.single()
        val row = dao.rows.value.values.single()
        assertEquals(PackLibrary.fingerprintDir(copy), row.fingerprint)
        assertEquals(true, row.allowed)
        s.runtime.call("poke", listOf(1L))
        s.runtime.afterFrame(4)
        idle()
        assertEquals(1, asked.size) // not asked again
    }

    @Test fun `an action the demo pack doesn't list in writes never asks, even with the setting on`() {
        val s = startConsenting()
        s.runtime.call("count", emptyList())
        s.runtime.afterFrame(2)
        idle()
        assertTrue(asked.isEmpty())
        assertEquals(listOf("action:count:${CompanionRuntime.NOT_A_WRITE_ACTION}"), actions())
    }

    @Test fun `hardcore refuses writes from the moment it is on, before the flows catch up`() {
        val s = startConsenting()
        s.runtime.call("poke", listOf(1L))
        s.runtime.afterFrame(2)
        idle()
        asked.single().answer(ConsentAnswer.ALLOW)
        idle()
        s.runtime.afterFrame(3)
        hardcore.value = true // no idle(): the decision flow hasn't seen it yet
        s.runtime.call("poke", listOf(1L))
        s.runtime.afterFrame(4)
        assertEquals(listOf("action:poke:null", "action:poke:${WritePolicy.HARDCORE}"), actions())
    }

    @Test fun `not now refuses the waiting tap and the next tap asks again`() {
        val s = startConsenting()
        s.runtime.call("poke", listOf(1L))
        s.runtime.afterFrame(2)
        idle()
        asked.single().answer(ConsentAnswer.NOT_NOW)
        s.runtime.afterFrame(3)
        assertEquals(listOf("action:poke:${WritePolicy.NOT_ANSWERED}"), actions())
        assertTrue(dao.rows.value.isEmpty())
        s.runtime.call("poke", listOf(1L))
        s.runtime.afterFrame(4)
        idle()
        assertEquals(2, asked.size)
    }

    @Test fun `no is stored and refuses the waiting tap`() {
        val s = startConsenting()
        s.runtime.call("poke", listOf(1L))
        s.runtime.afterFrame(2)
        idle()
        asked.single().answer(ConsentAnswer.DENY)
        idle()
        s.runtime.afterFrame(3)
        assertEquals(listOf("action:poke:${WritePolicy.NOT_ALLOWED}"), actions())
        assertEquals(false, dao.rows.value.values.single().allowed)
    }

    @Test fun `with the setting off nobody is asked`() {
        setting.value = false
        val s = startConsenting()
        s.runtime.call("poke", listOf(1L))
        s.runtime.afterFrame(2)
        idle()
        assertTrue(asked.isEmpty())
        assertEquals(listOf("action:poke:${WritePolicy.SETTING_OFF}"), actions())
    }

    @Test fun `a pack picked for a game it wasn't made for says so`() {
        val s = startConsenting(demo.copy(crc32 = 1L, packChoice = "snesduo-demo"))
        s.runtime.call("poke", listOf(1L))
        s.runtime.afterFrame(2)
        idle()
        assertEquals(ConsentText.NOT_FOR_THIS_GAME, asked.single().warning)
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
