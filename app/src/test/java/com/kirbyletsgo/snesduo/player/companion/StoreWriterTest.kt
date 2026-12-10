package com.kirbyletsgo.snesduo.player.companion

import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class StoreWriterTest {
    @Test fun `a drain writes the newest store once and later drains write nothing`() {
        val written = mutableListOf<String>()
        val w = StoreWriter { id, crc, json -> written += "$id:$crc:$json" }
        w.offer("pack", 1L, "a")
        w.offer("pack", 1L, "b")
        w.drain()
        w.drain()
        assertEquals(listOf("pack:1:b"), written)
    }

    @Test fun `stores of different games are each written`() {
        val written = mutableListOf<String>()
        val w = StoreWriter { id, crc, json -> written += "$id:$crc:$json" }
        w.offer("pack", 1L, "a")
        w.offer("pack", 2L, "b")
        w.drain()
        assertEquals(setOf("pack:1:a", "pack:2:b"), written.toSet())
    }

    @Test fun `an older store never lands after a newer one, and writes never overlap`() {
        val written = Collections.synchronizedList(mutableListOf<String>())
        var inside = 0
        var overlapped = false
        val periodicWriting = CountDownLatch(1)
        val shutdownOffered = CountDownLatch(1)
        val w = StoreWriter { _, _, json ->
            synchronized(this) {
                inside++
                if (inside > 1) overlapped = true
            }
            if (json == "periodic") {
                periodicWriting.countDown()
                shutdownOffered.await() // the slow periodic write is still going when the shutdown save comes in
            }
            written += json
            synchronized(this) { inside-- }
        }
        w.offer("pack", 1L, "periodic")
        val periodic = thread { w.drain() }
        periodicWriting.await()
        w.offer("pack", 1L, "shutdown")
        val shutdown = thread { w.drain() }
        shutdownOffered.countDown()
        periodic.join()
        shutdown.join()
        assertEquals(listOf("periodic", "shutdown"), written)
        assertFalse(overlapped)
    }

    @Test fun `a failed write leaves later stores to the next drain`() {
        val written = mutableListOf<String>()
        var fail = true
        val w = StoreWriter { _, _, json ->
            if (fail) {
                fail = false
                error("disk full")
            }
            written += json
        }
        w.offer("pack", 1L, "a")
        runCatching { w.drain() }
        w.offer("pack", 1L, "b")
        w.drain()
        assertEquals(listOf("b"), written)
    }
}
