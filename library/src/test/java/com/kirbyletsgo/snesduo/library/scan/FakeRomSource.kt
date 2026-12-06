package com.kirbyletsgo.snesduo.library.scan

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class FakeRomSource : RomSource {
    private val files = mutableMapOf<String, MutableList<RomDocument>>()
    private val contents = mutableMapOf<String, ByteArray>()
    val opened = mutableListOf<String>()
    val unreachable = mutableSetOf<String>()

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
        return files[folderUri].orEmpty().toList()
    }

    override fun open(fileUri: String): InputStream {
        opened += fileUri
        return ByteArrayInputStream(contents[fileUri] ?: throw IOException("missing $fileUri"))
    }
}
