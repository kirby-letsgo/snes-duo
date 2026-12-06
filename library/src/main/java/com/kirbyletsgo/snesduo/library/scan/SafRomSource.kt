package com.kirbyletsgo.snesduo.library.scan

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import com.kirbyletsgo.snesduo.library.rom.RomFiles
import java.io.IOException
import java.io.InputStream

/** Lists and opens ROMs in SAF folder trees the app holds a persisted read permission for. */
class SafRomSource(private val resolver: ContentResolver) : RomSource {
    override fun list(folderUri: String): List<RomDocument> {
        val tree = Uri.parse(folderUri)
        val out = mutableListOf<RomDocument>()
        val root = DocumentsContract.getTreeDocumentId(tree)
        val visited = hashSetOf(root)
        val pending = ArrayDeque<Pair<String, Int>>().apply { add(root to 0) }
        while (pending.isNotEmpty()) {
            val (parent, depth) = pending.removeFirst()
            val subfolders = mutableListOf<String>()
            listChildren(tree, parent, subfolders, out)
            if (depth < MAX_DEPTH) {
                subfolders.filter { visited.add(it) }.forEach { pending += it to depth + 1 }
            }
        }
        return out
    }

    private fun listChildren(
        tree: Uri,
        parent: String,
        subfolders: MutableList<String>,
        out: MutableList<RomDocument>
    ) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val cursor = resolver.query(children, COLUMNS, null, null, null) ?: throw IOException("Can't read $tree")
        cursor.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    subfolders += id
                } else if (RomFiles.isScannable(name)) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()
                    out += RomDocument(uri, name, c.getLong(3), c.getLong(4))
                }
            }
        }
    }

    override fun open(fileUri: String): InputStream =
        resolver.openInputStream(Uri.parse(fileUri)) ?: throw IOException("Couldn't open $fileUri")

    /** The folder's name as the document provider shows it. */
    fun folderName(treeUri: Uri): String {
        val doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        val name = resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        return name ?: treeUri.lastPathSegment ?: treeUri.toString()
    }

    private companion object {
        /** Deepest folder level scanned (guards against provider loops and absurd trees). */
        const val MAX_DEPTH = 8

        val COLUMNS = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
    }
}
