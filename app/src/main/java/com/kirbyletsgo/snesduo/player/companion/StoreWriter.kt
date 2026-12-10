package com.kirbyletsgo.snesduo.player.companion

import java.util.concurrent.ConcurrentHashMap

/**
 * Writes pack stores one at a time and newest last, whatever threads the writes run on. [offer] records the newest
 * store for a pack and game (each one is the whole store, so it replaces any not yet written); [drain] then writes
 * what is pending. Every [offer] must be followed by a [drain] (on any thread): the drain that runs after the newest
 * offer writes it, and an older one can't land after it because writes hold [lock].
 */
class StoreWriter(private val write: (packId: String, crc32: Long, json: String) -> Unit) {
    private data class Key(val packId: String, val crc32: Long)

    private val pending = ConcurrentHashMap<Key, String>()
    private val lock = Any()

    fun offer(packId: String, crc32: Long, json: String) {
        pending[Key(packId, crc32)] = json
    }

    /** Writes every pending store. A [write] that throws loses only that store; the exception is rethrown. */
    fun drain() {
        synchronized(lock) {
            for (key in pending.keys) {
                val json = pending.remove(key) ?: continue
                write(key.packId, key.crc32, json)
            }
        }
    }
}
