package com.kirbyletsgo.snesduo.saves

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Crash-safe file replacement: a reader sees either the old file or the complete new one. */
object AtomicFiles {
    /** Writes [bytes] to a temp file beside [target], syncs it to disk, then renames it over [target]. */
    fun write(target: File, bytes: ByteArray) {
        val dir = target.absoluteFile.parentFile
        if (dir == null || !dir.isDirectory) throw IOException("No folder for $target")
        val tmp = File.createTempFile(target.name.padEnd(3, '_'), ".tmp", dir)
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
    }
}
