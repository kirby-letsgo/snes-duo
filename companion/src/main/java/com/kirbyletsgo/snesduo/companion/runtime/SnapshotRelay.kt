package com.kirbyletsgo.snesduo.companion.runtime

import com.kirbyletsgo.snesduo.companion.JsonTree
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicReference

/**
 * Parses snapshot JSON on [executor] (one worker thread) and hands the map to [deliver]. A snapshot is the whole
 * screen's state, so one still waiting is replaced by a newer one rather than parsed for nothing (from gba-duo).
 * [offer] is called on the emulation thread and never blocks it.
 */
class SnapshotRelay(private val executor: Executor, private val deliver: (Map<String, Any?>) -> Unit) {
    private val latest = AtomicReference<String?>(null)

    fun offer(json: String) {
        if (latest.getAndSet(json) != null) return // the queued task will take this one
        try {
            executor.execute {
                val next = latest.getAndSet(null) ?: return@execute
                val values = runCatching { JsonTree.parseObject(next) }.getOrNull() ?: return@execute
                deliver(values)
            }
        } catch (ignored: RejectedExecutionException) {
            latest.set(null) // shut down: the game is ending
        }
    }
}
