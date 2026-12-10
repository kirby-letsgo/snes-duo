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
     * Writes [bytes] to a temp file of its own beside [target] (`.<name>.<random>.tmp`), syncs it, renames it over
     * [target] and syncs the folder. Writers that overlap each use their own temp file, so neither truncates the
     * other's; the last rename wins. Temp files left by a killed process (older than [STALE_MS], or the fixed
     * `.<name>.tmp` older versions used) are removed by the next write of the same file.
     */
    fun write(target: File, bytes: ByteArray) {
        val dir = target.absoluteFile.parentFile
        if (dir == null || !dir.isDirectory) throw IOException("No folder for $target")
        removeStale(dir, target.name)
        val tmp = File.createTempFile(".${target.name}.", TMP_SUFFIX, dir)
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

    private fun removeStale(dir: File, name: String) {
        File(dir, ".$name$TMP_SUFFIX").delete()
        val prefix = ".$name."
        val cutoff = System.currentTimeMillis() - STALE_MS
        dir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(TMP_SUFFIX) && f.lastModified() < cutoff }
            ?.forEach { it.delete() }
    }

    /** Makes the rename itself durable. Some filesystems refuse to open a folder; the rename is still atomic. */
    private fun syncFolder(dir: File) {
        try {
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (ignored: IOException) {
            // Not supported here.
        }
    }

    private const val TMP_SUFFIX = ".tmp"

    /** A temp file this old belongs to no running write. */
    private const val STALE_MS = 60_000L
}
