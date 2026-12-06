package com.kirbyletsgo.snesduo.companion

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * Installs a pack `.zip` into `packsDir/<id>`: extracts into a hidden temp folder with size limits and zip-slip
 * checks, loads it with [PackLoader], then swaps it into place. On any failure nothing installed changes and the
 * temp folder is removed. Does file IO: call off the main thread.
 */
object PackInstaller {
    class InstallException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** Uncompressed limits, counted while copying (a zip header's sizes are not trusted). */
    data class Limits(
        val maxEntries: Int = 512,
        val maxEntryBytes: Long = 16L * 1024 * 1024,
        val maxTotalBytes: Long = 64L * 1024 * 1024
    )

    fun install(zipFile: File, packsDir: File, limits: Limits = Limits()): PackManifest {
        packsDir.mkdirs()
        val temp = File(packsDir, ".tmp-${UUID.randomUUID()}")
        try {
            temp.mkdirs()
            try {
                zipFile.inputStream().use { extract(it, temp, limits) }
            } catch (e: ZipException) {
                throw InstallException("Not a valid zip file: ${e.message}", e)
            }
            val root = packRoot(temp)
            val pack = when (val result = PackLoader.load(root)) {
                is PackLoader.Result.Ok -> result.pack
                is PackLoader.Result.Failed -> refuse("${result.problem.file}: ${result.problem.message}")
            }
            swapIn(root, File(packsDir, pack.manifest.id))
            return pack.manifest
        } catch (e: IOException) {
            throw InstallException(e.message ?: "Couldn't read the pack", e)
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun extract(input: InputStream, dest: File, limits: Limits) {
        val destRoot = dest.canonicalPath
        var entries = 0
        var total = 0L
        ZipInputStream(input).use { zis ->
            for (entry in generateSequence { zis.nextEntry }.filterNot { isJunk(it.name) }) {
                val name = entry.name
                if (++entries > limits.maxEntries) refuse("Too many files (more than ${limits.maxEntries})")
                val out = File(dest, name)
                val resolved = out.canonicalPath
                val inside = resolved == destRoot || resolved.startsWith(destRoot + File.separator)
                if (!isSafeName(name) || !inside) refuse("Unsafe zip entry: $name")
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    total += copyLimited(zis, out, name, limits.maxEntryBytes, limits.maxTotalBytes - total)
                }
            }
        }
    }

    /** Copies one entry, failing as soon as it passes [maxEntry] bytes or the [remaining] total allowance. */
    private fun copyLimited(input: InputStream, out: File, name: String, maxEntry: Long, remaining: Long): Long {
        var written = 0L
        val buffer = ByteArray(COPY_BUFFER)
        out.outputStream().use { stream ->
            var n = input.read(buffer)
            while (n >= 0) {
                written += n
                if (written > maxEntry) refuse("$name is too large (over ${maxEntry / 1024} KiB)")
                if (written > remaining) refuse("The pack is too large when unpacked")
                stream.write(buffer, 0, n)
                n = input.read(buffer)
            }
        }
        return written
    }

    private fun isJunk(name: String): Boolean =
        name.split('/').any { it == "__MACOSX" || it.startsWith("._") || it == ".DS_Store" }

    private fun isSafeName(name: String): Boolean = name.isNotEmpty() &&
        !name.startsWith("/") &&
        '\\' !in name &&
        '\u0000' !in name &&
        name.split('/').none { it == ".." }

    /** The folder holding `manifest.json`: the zip's root, or its only top-level folder. */
    private fun packRoot(temp: File): File {
        if (File(temp, "manifest.json").isFile) return temp
        val only = temp.listFiles().orEmpty().singleOrNull()
        if (only != null && only.isDirectory && File(only, "manifest.json").isFile) return only
        refuse("manifest.json: missing (it must be at the top of the zip)")
    }

    /** Moves [source] to [target]; an existing [target] is kept aside until the move worked, then deleted. */
    private fun swapIn(source: File, target: File) {
        val old = File(target.parentFile, ".old-${UUID.randomUUID()}")
        val hadOld = target.exists()
        if (hadOld && !target.renameTo(old)) refuse("Couldn't replace the installed pack")
        if (!source.renameTo(target)) {
            if (hadOld) old.renameTo(target)
            refuse("Couldn't install the pack")
        }
        if (hadOld) old.deleteRecursively()
    }

    private fun refuse(message: String): Nothing = throw InstallException(message)

    private const val COPY_BUFFER = 64 * 1024
}
