package com.kirbyletsgo.snesduo.library.scan

/**
 * Whether a folder's persisted read grant may be released. A grant belongs to the exact tree URI that was picked (a
 * folder picked inside another has its own), so it may go only when no folder still configured has the same URI.
 * ROM folders and the artwork folder may be the same tree. Pure JVM.
 */
object SafGrants {
    fun mayRelease(uri: String, stillConfigured: List<String>): Boolean = uri !in stillConfigured
}
