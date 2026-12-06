package com.kirbyletsgo.snesduo.saves

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Crash-safe file replacement: a reader sees either the old file or the complete new one. */
object AtomicFiles {
    /**
     * Writes [bytes] to `.<name>.tmp` beside [target], syncs it, renames it over [target] and syncs the folder.
     * There is one writer per folder, so the temp name is fixed and a leftover from a killed process is simply
     * overwritten (never accumulates).
     */
    fun write(target: File, bytes: ByteArray) {
        val dir = target.absoluteFile.parentFile
        if (dir == null || !dir.isDirectory) throw IOException("No folder for $target")
        val tmp = File(dir, ".${target.name}.tmp")
        tmp.delete()
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        syncFolder(dir)
    }

    /** Makes the rename itself durable. Some filesystems refuse to open a folder; the rename is still atomic. */
    private fun syncFolder(dir: File) {
        try {
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (ignored: IOException) {
            // Not supported here.
        }
    }
}
