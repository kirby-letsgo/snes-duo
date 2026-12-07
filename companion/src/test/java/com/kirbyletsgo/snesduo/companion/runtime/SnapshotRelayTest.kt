package com.kirbyletsgo.snesduo.companion.runtime

import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotRelayTest {
    private val queued = ArrayDeque<Runnable>()
    private val delivered = mutableListOf<Map<String, Any?>>()
    private val relay = SnapshotRelay(Executor { queued.addLast(it) }) { delivered += it }

    @Test fun `only the newest waiting snapshot is parsed`() {
        relay.offer("""{"a":1}""")
        relay.offer("""{"a":2}""")
        assertEquals(1, queued.size)
        queued.removeFirst().run()
        assertEquals(listOf(mapOf("a" to 2L)), delivered)
    }

    @Test fun `a later snapshot queues a new task`() {
        relay.offer("""{"a":1}""")
        queued.removeFirst().run()
        relay.offer("""{"a":2}""")
        assertEquals(1, queued.size)
        queued.removeFirst().run()
        assertEquals(listOf(mapOf("a" to 1L), mapOf("a" to 2L)), delivered)
    }

    @Test fun `unparseable json is dropped`() {
        relay.offer("nope")
        queued.removeFirst().run()
        assertTrue(delivered.isEmpty())
        relay.offer("{}")
        queued.removeFirst().run()
        assertEquals(listOf(emptyMap<String, Any?>()), delivered)
    }

    @Test fun `a shut down executor drops snapshots instead of throwing`() {
        val closed = SnapshotRelay(Executor { throw RejectedExecutionException() }) { delivered += it }
        closed.offer("{}")
        closed.offer("{}")
        assertTrue(delivered.isEmpty())
    }
}
