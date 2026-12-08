package com.kirbyletsgo.snesduo.library.artwork

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.io.InputStream

/** Where artwork-folder images come from: a SAF tree in the app, a map in tests. Blocking IO. */
interface ArtworkFolderSource {
    /** Images under [treeUri], up to [ArtworkFolderIndex.MAX_DEPTH] folders deep. IOException/SecurityException. */
    fun list(treeUri: String): List<ArtworkImage>

    /** Opens an image returned by [list]. Throws IOException if it can't. */
    fun open(uri: String): InputStream
}

/** Lists images in a SAF folder tree the app holds a persisted read permission for. */
class SafArtworkSource(private val resolver: ContentResolver) : ArtworkFolderSource {
    override fun list(treeUri: String): List<ArtworkImage> {
        val tree = Uri.parse(treeUri)
        val root = DocumentsContract.getTreeDocumentId(tree)
        val out = mutableListOf<ArtworkImage>()
        val visited = hashSetOf(root)
        val pending = ArrayDeque<Pair<String, List<String>>>().apply { add(root to emptyList()) }
        while (pending.isNotEmpty()) {
            val (parent, dirs) = pending.removeFirst()
            for ((id, name) in listChildren(tree, parent, dirs, out)) {
                if (dirs.size < ArtworkFolderIndex.MAX_DEPTH && visited.add(id)) pending += id to dirs + name
            }
        }
        return out
    }

    /** Adds [parent]'s images to [out] and returns its subfolders as (document id, name). */
    private fun listChildren(
        tree: Uri,
        parent: String,
        dirs: List<String>,
        out: MutableList<ArtworkImage>
    ): List<Pair<String, String>> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val cursor = resolver.query(children, COLUMNS, null, null, null)
            ?: throw IOException("Can't read the artwork folder")
        val subfolders = mutableListOf<Pair<String, String>>()
        cursor.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    subfolders += id to name
                } else if (ArtworkFolderIndex.isImageName(name)) {
                    out += ArtworkImage(dirs, name, DocumentsContract.buildDocumentUriUsingTree(tree, id).toString())
                }
            }
        }
        return subfolders
    }

    override fun open(uri: String): InputStream =
        resolver.openInputStream(Uri.parse(uri)) ?: throw IOException("Couldn't open an artwork image")

    private companion object {
        val COLUMNS = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
    }
}
