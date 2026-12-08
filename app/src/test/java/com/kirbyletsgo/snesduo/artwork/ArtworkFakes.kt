package com.kirbyletsgo.snesduo.artwork

import com.kirbyletsgo.snesduo.library.artwork.ArtworkFolderSource
import com.kirbyletsgo.snesduo.library.artwork.ArtworkImage
import com.kirbyletsgo.snesduo.library.artwork.HttpReply
import com.kirbyletsgo.snesduo.library.artwork.ScraperHttp
import com.kirbyletsgo.snesduo.library.scan.RomDocument
import com.kirbyletsgo.snesduo.library.scan.RomSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MapRomSource : RomSource {
    val files = mutableMapOf<String, ByteArray>()

    /** Runs as each file is opened (on an IO thread), e.g. to change a game mid-lookup. */
    @Volatile var onOpen: () -> Unit = {}

    override fun list(folderUri: String): List<RomDocument> = emptyList()

    override fun open(fileUri: String): InputStream {
        onOpen()
        return ByteArrayInputStream(files[fileUri] ?: throw IOException("gone"))
    }
}

class MapArtworkSource : ArtworkFolderSource {
    private val images = mutableMapOf<ArtworkImage, ByteArray>()

    /** Thrown by [list], like a misbehaving document provider. */
    var failure: Exception? = null

    fun put(path: String, bytes: ByteArray) {
        val parts = path.split('/')
        images[ArtworkImage(parts.dropLast(1), parts.last(), "art/$path")] = bytes
    }

    override fun list(treeUri: String): List<ArtworkImage> = failure?.let { throw it } ?: images.keys.toList()

    override fun open(uri: String): InputStream =
        ByteArrayInputStream(images.entries.firstOrNull { it.key.uri == uri }?.value ?: throw IOException("gone"))
}

/** Answers requests from [replies] in order (404 when it runs out) and records the URLs. Called on IO threads. */
class ScriptedHttp : ScraperHttp {
    val urls: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    val replies = ArrayDeque<HttpReply>()

    @Volatile var onRequest: () -> Unit = {}

    override fun get(url: String, maxBytes: Int): HttpReply {
        urls += url
        onRequest()
        return synchronized(replies) { replies.removeFirstOrNull() } ?: HttpReply(404, ByteArray(0))
    }
}

fun zipOf(name: String, data: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(data)
        zip.closeEntry()
    }
    return out.toByteArray()
}

/** A hand-written jeuInfos reply with one US box-2D at [boxUrl]. */
fun jeuInfos(boxUrl: String) = HttpReply(
    200,
    """{"response":{"jeu":{"id":"90001","noms":[{"region":"us","text":"Test Quest"}],
       "medias":[{"type":"box-2D","region":"us","format":"png","url":"$boxUrl"}]}}}""".toByteArray()
)
