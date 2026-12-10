package com.kirbyletsgo.snesduo.companion.runtime

import com.kirbyletsgo.snesduo.companion.ScriptFailure
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionRuntimeTest {
    private class FakeHost : PackScriptHost {
        val log = mutableListOf<String>()
        var loadError: String? = null
        var update: (Long) -> ScriptResult = { ScriptResult.Ok("""{"f":$it}""") }
        var actionResult: ScriptResult = ScriptResult.Ok(null)
        var store: String? = null

        override fun load(source: ByteArray, packDir: File, cartMap: CartMap, store: Map<String, Any?>): String? {
            log += "load:${String(source)}:${cartMap.name}:${store.keys.sorted()}"
            return loadError
        }

        override fun setUi(ui: Map<String, Any?>): String? {
            log += "ui:$ui"
            return null
        }

        override fun update(frame: Long): ScriptResult {
            log += "update:$frame"
            return update.invoke(frame)
        }

        override fun action(name: String, args: List<Any?>, denyReason: String?): ScriptResult {
            log += "action:$name:$args:$denyReason"
            return actionResult
        }

        override fun takeStore(): String? = store.also { store = null }

        override fun unload() {
            log += "unload"
        }
    }

    private class Events : RuntimeListener {
        val log = mutableListOf<String>()
        var failure: ScriptFailure? = null
        override fun onSnapshot(json: String) {
            log += "snapshot:$json"
        }
        override fun onActionResult(json: String) {
            log += "result:$json"
        }
        override fun onFailure(failure: ScriptFailure?) {
            log += "failure:${failure?.message}:${failure?.paused}"
            this.failure = failure
        }
        override fun onStoreChanged(packId: String, json: String) {
            log += "store:$packId:$json"
        }
        override fun onConsentNeeded(packId: String) {
            log += "consent:$packId"
        }

        override fun onShutdown() {
            log += "shutdown"
        }
    }

    private var now = 0L
    private var fps = 60.0
    private val host = FakeHost()
    private val events = Events()
    private val runtime = CompanionRuntime(host, events, fps = { fps }, clock = { now })

    private fun pack(
        source: String = "src",
        tickHz: Int = 10,
        store: Map<String, Any?> = emptyMap(),
        writes: Set<String>? = null
    ) = RuntimePack("demo", File("."), source.toByteArray(), tickHz, CartMap.LOROM, store, writes)

    private fun frames(range: LongRange) = range.forEach { runtime.afterFrame(it) }
    private fun updates() = host.log.filter { it.startsWith("update:") }

    @Test fun `loads on the next frame and ticks at tickHz`() {
        runtime.attach(pack(store = mapOf("a" to 1L)))
        frames(1L..13L)
        assertEquals("load:src:LOROM:[a]", host.log.first())
        assertEquals(listOf("update:1", "update:7", "update:13"), updates())
    }

    @Test fun `PAL games tick on their own frame rate`() {
        fps = 50.0
        runtime.attach(pack())
        frames(1L..11L)
        assertEquals(listOf("update:1", "update:6", "update:11"), updates())
    }

    @Test fun `snapshots reach the listener`() {
        runtime.attach(pack())
        frames(1L..1L)
        assertEquals(listOf("snapshot:{\"f\":1}"), events.log)
    }

    @Test fun `ui goes to the script before the tick and again after a reload`() {
        runtime.attach(pack())
        frames(1L..1L)
        runtime.setUi(mapOf("page" to "items"))
        frames(2L..2L)
        assertEquals(listOf("ui:{page=items}", "update:2"), host.log.takeLast(2))
        runtime.attach(pack("other"))
        frames(3L..3L)
        assertEquals(listOf("unload", "load:other:LOROM:[]", "ui:{page=items}", "update:3"), host.log.takeLast(4))
    }

    @Test fun `actions run with the deny reason and trigger a tick`() {
        runtime.writeDecision = { WriteDecision.Denied("nope") }
        host.actionResult = ScriptResult.Ok("""{"set":{"a":1}}""")
        runtime.attach(pack())
        frames(1L..1L)
        host.log.clear()
        events.log.clear()
        runtime.call("poke", listOf(1L))
        frames(2L..2L)
        assertEquals(listOf("action:poke:[1]:nope", "update:2"), host.log)
        assertEquals(listOf("result:{\"set\":{\"a\":1}}", "snapshot:{\"f\":2}"), events.log)
    }

    @Test fun `allowed actions get no deny reason`() {
        runtime.writeDecision = { WriteDecision.Allowed }
        runtime.attach(pack())
        runtime.call("poke", emptyList())
        frames(1L..1L)
        assertTrue(host.log.contains("action:poke:[]:null"))
    }

    @Test fun `ask holds actions and asks once until the answer changes`() {
        var decision: WriteDecision = WriteDecision.Ask
        runtime.writeDecision = { decision }
        runtime.attach(pack())
        frames(1L..1L)
        runtime.call("poke", emptyList())
        frames(2L..3L)
        assertTrue(host.log.none { it.startsWith("action:") })
        assertEquals(1, events.log.count { it == "consent:demo" })
        decision = WriteDecision.Allowed
        runtime.writeAccessChanged()
        frames(4L..4L)
        assertTrue(host.log.contains("action:poke:[]:null"))
    }

    @Test fun `an unanswered question refuses the waiting actions once and asks again on the next tap`() {
        runtime.writeDecision = { WriteDecision.Ask }
        runtime.attach(pack())
        frames(1L..1L)
        runtime.call("poke", listOf(1L))
        runtime.call("poke", listOf(2L))
        frames(2L..2L)
        assertEquals(1, events.log.count { it == "consent:demo" })
        runtime.refuseWaiting("not now")
        frames(3L..3L)
        assertEquals(
            listOf("action:poke:[1]:not now", "action:poke:[2]:not now"),
            host.log.filter { it.startsWith("action:") }
        )
        runtime.call("poke", listOf(3L))
        frames(4L..4L)
        assertEquals(2, events.log.count { it == "consent:demo" })
        assertEquals(2, host.log.count { it.startsWith("action:") })
    }

    @Test fun `a refusal that arrives after the answer changed does nothing`() {
        var decision: WriteDecision = WriteDecision.Ask
        runtime.writeDecision = { decision }
        runtime.attach(pack())
        frames(1L..1L)
        runtime.refuseWaiting("not now")
        decision = WriteDecision.Allowed
        runtime.call("poke", emptyList())
        frames(2L..2L)
        assertTrue(host.log.contains("action:poke:[]:null"))
    }

    @Test fun `a late refusal kept while off screen doesn't refuse a later question`() {
        var decision: WriteDecision = WriteDecision.Ask
        runtime.writeDecision = { decision }
        runtime.attach(pack())
        frames(1L..1L)
        runtime.call("poke", emptyList())
        frames(2L..2L) // asked
        decision = WriteDecision.Allowed
        runtime.writeAccessChanged()
        frames(3L..3L) // the wait ended: poke ran
        runtime.setOnScreen(false)
        runtime.refuseWaiting("late") // the old question's "not now", after all
        frames(4L..4L)
        decision = WriteDecision.Ask // revoked
        runtime.writeAccessChanged()
        runtime.setOnScreen(true)
        runtime.call("poke", emptyList())
        frames(5L..5L)
        assertEquals(2, events.log.count { it == "consent:demo" })
        assertTrue(host.log.none { it.endsWith(":late") })
    }

    @Test fun `the first allowed action makes a safety save first, once per loaded pack`() {
        var saves = 0
        runtime.writeDecision = { WriteDecision.Allowed }
        runtime.beforeFirstWrite = {
            host.log += "safety"
            saves++
            true
        }
        runtime.attach(pack())
        frames(1L..1L)
        runtime.call("poke", emptyList())
        runtime.call("poke", emptyList())
        frames(2L..2L)
        assertEquals(
            listOf("safety", "action:poke:[]:null", "action:poke:[]:null"),
            host.log.filter {
                it != "update:2"
            }.drop(2)
        )
        assertEquals(1, saves)
        runtime.attach(pack(source = "other"))
        frames(3L..3L)
        runtime.call("poke", emptyList())
        frames(4L..4L)
        assertEquals(2, saves)
    }

    @Test fun `a failed safety save refuses the write and is tried again on the next action`() {
        var ok = false
        runtime.writeDecision = { WriteDecision.Allowed }
        runtime.beforeFirstWrite = { ok }
        runtime.attach(pack())
        frames(1L..1L)
        runtime.call("poke", emptyList())
        frames(2L..2L)
        assertTrue(host.log.contains("action:poke:[]:${CompanionRuntime.SAFETY_SAVE_FAILED}"))
        ok = true
        runtime.call("poke", emptyList())
        frames(3L..3L)
        assertTrue(host.log.contains("action:poke:[]:null"))
    }

    @Test fun `refused actions make no safety save`() {
        var saves = 0
        runtime.writeDecision = { WriteDecision.Denied("no") }
        runtime.beforeFirstWrite = {
            saves++
            true
        }
        runtime.attach(pack())
        frames(1L..1L)
        runtime.call("poke", emptyList())
        frames(2L..2L)
        assertTrue(host.log.contains("action:poke:[]:no"))
        assertEquals(0, saves)
    }

    @Test fun `only actions listed in writes ask, and the others are refused their writes without asking`() {
        var saves = 0
        runtime.writeDecision = { WriteDecision.Ask }
        runtime.beforeFirstWrite = {
            saves++
            true
        }
        runtime.attach(pack(writes = setOf("poke")))
        frames(1L..1L)
        runtime.call("count", emptyList())
        frames(2L..2L)
        assertEquals(
            listOf("action:count:[]:${CompanionRuntime.NOT_A_WRITE_ACTION}"),
            host.log.filter {
                it.startsWith("action:")
            }
        )
        assertTrue(events.log.none { it.startsWith("consent:") })
        runtime.call("poke", emptyList())
        frames(3L..3L)
        assertEquals(1, events.log.count { it == "consent:demo" })
        assertEquals(0, saves)
    }

    @Test fun `an unlisted action never makes a safety save, even when writes are allowed`() {
        var saves = 0
        runtime.writeDecision = { WriteDecision.Allowed }
        runtime.beforeFirstWrite = {
            saves++
            true
        }
        runtime.attach(pack(writes = setOf("poke")))
        frames(1L..1L)
        runtime.call("count", emptyList())
        frames(2L..2L)
        assertEquals(0, saves)
        runtime.call("poke", emptyList())
        frames(3L..3L)
        assertEquals(1, saves)
        assertTrue(host.log.contains("action:poke:[]:null"))
    }

    @Test fun `without writes every action asks`() {
        runtime.writeDecision = { WriteDecision.Ask }
        runtime.attach(pack(writes = null))
        frames(1L..1L)
        runtime.call("count", emptyList())
        frames(2L..2L)
        assertEquals(1, events.log.count { it == "consent:demo" })
        assertTrue(host.log.none { it.startsWith("action:") })
    }

    @Test fun `three failed updates pause the script until retry`() {
        host.update = { ScriptResult.Failed("boom") }
        runtime.attach(pack())
        frames(1L..30L)
        assertEquals(3, updates().size)
        assertEquals(listOf("failure:boom:false", "failure:boom:false", "failure:boom:true"), events.log)
        host.update = { ScriptResult.Ok("""{"f":$it}""") }
        runtime.retry()
        frames(31L..31L)
        assertEquals(listOf("failure:null:null", "snapshot:{\"f\":31}"), events.log.takeLast(2))
    }

    @Test fun `a good update clears the failure card`() {
        var fail = true
        host.update = { if (fail) ScriptResult.Failed("once") else ScriptResult.Ok("{}") }
        runtime.attach(pack())
        frames(1L..1L)
        fail = false
        frames(2L..7L)
        assertEquals(listOf("failure:once:false", "failure:null:null", "snapshot:{}"), events.log)
    }

    @Test fun `a load error shows a paused card and retry reloads`() {
        host.loadError = "main.lua:1: syntax error"
        runtime.attach(pack())
        frames(1L..2L)
        assertEquals(listOf("failure:main.lua:1: syntax error:true"), events.log)
        assertTrue(updates().isEmpty())
        host.loadError = null
        runtime.retry()
        frames(3L..3L)
        assertEquals(2, host.log.count { it.startsWith("load:") })
        assertEquals("unload", host.log[host.log.indexOfLast { it.startsWith("load:") } - 1])
        assertEquals(listOf("failure:null:null", "snapshot:{\"f\":3}"), events.log.takeLast(2))
    }

    @Test fun `store changes are saved at most every two seconds and on detach`() {
        runtime.attach(pack())
        host.store = """{"a":1}"""
        frames(1L..1L)
        assertTrue(events.log.none { it.startsWith("store:") })
        now = 2_500
        frames(2L..2L)
        assertTrue(events.log.contains("store:demo:{\"a\":1}"))
        host.store = """{"a":2}"""
        now = 3_000
        frames(3L..3L)
        assertTrue(events.log.none { it == "store:demo:{\"a\":2}" })
        runtime.attach(null)
        frames(4L..4L)
        assertTrue(events.log.contains("store:demo:{\"a\":2}"))
        assertEquals("unload", host.log.last())
    }

    @Test fun `while paused only requested work runs`() {
        runtime.attach(pack())
        runtime.whilePaused(0)
        host.log.clear()
        repeat(3) { runtime.whilePaused(0) }
        assertTrue(host.log.isEmpty())
        runtime.call("go", emptyList())
        runtime.whilePaused(0)
        assertEquals(listOf("action:go:[]:${CompanionRuntime.DEFAULT_DENY}", "update:0"), host.log)
    }

    @Test fun `without a pack nothing loads and calls are dropped`() {
        runtime.call("go", emptyList())
        frames(1L..3L)
        assertTrue(host.log.isEmpty())
    }

    @Test fun `unload follows failed loads, which the host must tolerate, and a second shutdown does nothing`() {
        host.loadError = "bad"
        runtime.attach(pack())
        frames(1L..1L)
        runtime.retry()
        frames(2L..2L)
        runtime.shutdown()
        runtime.shutdown()
        assertEquals(listOf("load:src:LOROM:[]", "unload", "load:src:LOROM:[]", "unload"), host.log)
        assertTrue(events.log.none { it.startsWith("store:") })
    }

    @Test fun `while off screen it stops ticking but keeps the script, and resumes with a tick`() {
        runtime.attach(pack())
        frames(1L..1L)
        runtime.setOnScreen(false)
        runtime.call("go", emptyList())
        frames(2L..20L)
        assertEquals(listOf("update:1"), updates())
        assertTrue(host.log.none { it == "unload" || it.startsWith("action:") })
        runtime.setOnScreen(true)
        frames(21L..21L)
        assertEquals(listOf("update:1", "update:21"), updates())
        assertTrue(host.log.contains("action:go:[]:${CompanionRuntime.DEFAULT_DENY}"))
        assertEquals(1, host.log.count { it.startsWith("load:") })
    }

    @Test fun `off screen from the start, the pack loads only once it is shown`() {
        runtime.setOnScreen(false)
        runtime.attach(pack())
        frames(1L..5L)
        assertTrue(host.log.isEmpty())
        runtime.setOnScreen(true)
        frames(6L..6L)
        assertEquals(listOf("load:src:LOROM:[]", "update:6"), host.log)
    }

    @Test fun `shutdown works while off screen`() {
        runtime.attach(pack())
        frames(1L..1L)
        runtime.setOnScreen(false)
        host.store = "{}"
        runtime.shutdown()
        assertTrue(events.log.contains("store:demo:{}"))
        assertEquals("unload", host.log.last())
    }

    @Test fun `a stopped companion shows a switched-off card`() {
        runtime.reportStopped("Companion stopped")
        assertEquals(listOf("failure:Companion stopped:true"), events.log)
        assertTrue(events.failure!!.switchedOff)
    }

    @Test fun `shutdown saves the store and unloads`() {
        runtime.attach(pack())
        frames(1L..1L)
        host.store = "{}"
        runtime.shutdown()
        assertEquals(listOf("store:demo:{}", "shutdown"), events.log.takeLast(2))
        assertEquals("unload", host.log.last())
    }

    @Test fun `retired before the first frame, nothing ever loads`() {
        runtime.attach(pack())
        assertEquals(false, runtime.retire())
        frames(1L..3L)
        assertTrue(host.log.isEmpty())
    }

    @Test fun `retired with a script loaded, it says so and the shutdown still reports`() {
        runtime.attach(pack())
        frames(1L..1L)
        assertEquals(true, runtime.retire())
        runtime.shutdown()
        assertEquals("shutdown", events.log.last())
        assertEquals(false, runtime.retire())
    }

    @Test fun `abandoning reports a shutdown without calling the host`() {
        runtime.attach(pack())
        frames(1L..1L)
        host.log.clear()
        runtime.abandon()
        assertTrue(host.log.isEmpty())
        assertEquals("shutdown", events.log.last())
        assertEquals(false, runtime.retire())
    }
}
