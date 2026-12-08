package com.kirbyletsgo.snesduo.library.scan

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import com.kirbyletsgo.snesduo.library.db.LibraryDao
import com.kirbyletsgo.snesduo.library.db.RomFolderEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Adding a folder keeps read access across reboots; removing it forgets its games but never deletes files. */
class RomFolders(
    private val resolver: ContentResolver,
    private val dao: LibraryDao,
    private val scanner: LibraryScanner,
    private val source: SafRomSource,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Other folders holding read grants (the artwork folder), so removing a ROM folder never drops theirs. */
    private val otherGrants: suspend () -> List<String> = { emptyList() }
) {
    /** Throws SecurityException if the picker's grant can't be persisted. */
    suspend fun add(treeUri: Uri) = withContext(Dispatchers.IO) {
        resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        dao.upsertFolder(RomFolderEntity(treeUri.toString(), source.folderName(treeUri), clock()))
    }

    suspend fun remove(uri: String) = withContext(Dispatchers.IO) {
        scanner.removeFolder(uri)
        val stillConfigured = dao.folders().map { it.uri } + otherGrants()
        if (SafGrants.mayRelease(uri, stillConfigured)) {
            try {
                resolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (ignored: SecurityException) {
                // Already gone (e.g. revoked in system settings).
            }
        }
    }
}
