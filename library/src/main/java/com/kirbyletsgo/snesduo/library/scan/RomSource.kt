package com.kirbyletsgo.snesduo.library.scan

import java.io.InputStream

/** A scannable file (`.sfc`, `.smc`, `.zip`) in a ROM folder. */
data class RomDocument(val uri: String, val name: String, val sizeBytes: Long, val lastModified: Long)

/** Where ROM files come from: SAF folders in the app, a map in tests. */
interface RomSource {
    /** Every scannable file under [folderUri], recursively. Throws IOException or SecurityException if unreadable. */
    fun list(folderUri: String): List<RomDocument>

    /** Opens a file returned by [list]. Throws IOException if it can't. */
    fun open(fileUri: String): InputStream
}
