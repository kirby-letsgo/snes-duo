package com.kirbyletsgo.snesduo.library.scan

import com.kirbyletsgo.snesduo.library.rom.RomFiles
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class FakeRomSource : RomSource {
    private val files = mutableMapOf<String, MutableList<RomDocument>>()
    private val contents = mutableMapOf<String, ByteArray>()
    val opened = mutableListOf<String>()
    val unreachable = mutableSetOf<String>()
    val broken = mutableSetOf<String>()

    fun put(folder: String, name: String, bytes: ByteArray, modified: Long = 1L): RomDocument {
        val doc = RomDocument("$folder/$name", name, bytes.size.toLong(), modified)
        val list = files.getOrPut(folder) { mutableListOf() }
        list.removeAll { it.uri == doc.uri }
        list += doc
        contents[doc.uri] = bytes
        return doc
    }

    fun remove(folder: String, name: String) {
        files[folder]?.removeAll { it.name == name }
    }

    override fun list(folderUri: String): List<RomDocument> {
        if (folderUri in unreachable) throw IOException("gone")
        if (folderUri in broken) error("provider crashed")
        return files[folderUri].orEmpty().filter { RomFiles.isScannable(it.name) }
    }

    /** Runs while a file is opened, i.e. in the middle of a scan. */
    var onOpen: (String) -> Unit = {}

    override fun open(fileUri: String): InputStream {
        opened += fileUri
        onOpen(fileUri)
        return ByteArrayInputStream(contents[fileUri] ?: throw IOException("missing $fileUri"))
    }
}
