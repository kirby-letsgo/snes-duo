package com.kirbyletsgo.snesduo.library.artwork

import com.kirbyletsgo.snesduo.library.db.CoverState
import java.io.File
import kotlinx.coroutines.sync.Mutex

/**
 * The cover cache folder and the [lock] that every change to it, and to the game rows' cover columns, runs under
 * (the app's `Covers` and the library scanner share it).
 */
class CoverDir(val dir: File, val lock: Mutex = Mutex()) {
    /**
     * Deletes every file in [dir] that no game row points at ([referencedPaths]): covers of games that left the
     * library, a store that lost its row, a leftover temp file. Call with [lock] held. Returns the count deleted.
     */
    fun deleteUnreferenced(referencedPaths: Collection<String>): Int {
        val keep = referencedPaths.mapTo(HashSet()) { File(it).absoluteFile }
        val orphans = dir.listFiles { f -> f.isFile && f.absoluteFile !in keep }.orEmpty()
        return orphans.count { it.delete() }
    }

    companion object {
        /**
         * The cover columns a row carried over from an earlier row may keep: a SET cover whose file is gone (deleted
         * by a cover change meanwhile) becomes NONE, so the row never points at a missing file.
         */
        fun carried(path: String?, state: Int): Pair<String?, Int> = when {
            state != CoverState.SET -> path to state
            path != null && File(path).isFile -> path to state
            else -> null to CoverState.NONE
        }
    }
}
