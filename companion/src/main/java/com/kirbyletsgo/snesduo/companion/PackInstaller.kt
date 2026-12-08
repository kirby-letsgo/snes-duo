package com.kirbyletsgo.snesduo.companion

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * Installs a pack `.zip` into `packsDir/<id>`: extracts into a hidden temp folder with size limits and zip-slip
 * checks, loads it with [PackLoader], then swaps it into place. On any failure nothing installed changes, the temp
 * folder is removed, and the caller gets an [InstallException] with a readable message (never another exception from
 * a malformed zip). Installs run one at a time. Does file IO: call off the main thread.
 */
object PackInstaller {
    class InstallException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** Uncompressed limits, counted while copying (a zip header's sizes are not trusted). Every entry counts. */
    data class Limits(
        val maxEntries: Int = 512,
        val maxEntryBytes: Long = 16L * 1024 * 1024,
        val maxTotalBytes: Long = 64L * 1024 * 1024
    )

    /** Decides, under the install lock, whether a freshly extracted and valid pack replaces what is installed. */
    fun interface ReplacePolicy {
        /**
         * [existingDir]/[existing]: the installed pack with the incoming id (both null when none, [existing] null
         * when its manifest can't be read); [incomingDir]/[incoming]: the extracted pack about to be swapped in.
         */
        fun shouldReplace(
            existingDir: File?,
            existing: PackManifest?,
            incomingDir: File,
            incoming: PackManifest
        ): Boolean
    }

    /** Serializes installs and [recoverStale] (in this process): two installs never swap the same folder at once. */
    private val lock = Any()

    private const val TEMP_PREFIX = ".tmp-"
    private const val OLD_PREFIX = ".old-"
    private const val COPY_BUFFER = 64 * 1024

    /** Android 14+'s ZipPathValidator rejects ".." and absolute entry names itself, with this message. */
    private const val ANDROID_UNSAFE_PATH = "Invalid zip entry path"

    fun install(zipFile: File, packsDir: File, limits: Limits = Limits()): PackManifest =
        installIf(zipFile, packsDir, limits) { _, _, _, _ -> true }
            ?: throw InstallException("Couldn't install the pack")

    /**
     * [install], except that [replace] decides, while the install lock is held, whether the pack replaces the
     * installed one with its id. Returns null (and changes nothing) when it says no. A throwing [replace] is an
     * [InstallException], like any other failure.
     */
    @Suppress("TooGenericExceptionCaught") // a malformed zip or a policy may throw anything; see installFailure()
    fun installIf(zipFile: File, packsDir: File, limits: Limits = Limits(), replace: ReplacePolicy): PackManifest? =
        synchronized(lock) {
            try {
                installLocked(zipFile, packsDir, limits, replace)
            } catch (e: Throwable) {
                throw installFailure(e)
            }
        }

    /**
     * Cleans up after an install that was interrupted (process killed): removes leftover `.tmp-*` folders, and puts
     * a `.old-*` folder (a pack kept aside during a swap) back if its pack folder is missing, else deletes it.
     * Called before every install and when a [PackStore] first reads the folder.
     */
    fun recoverStale(packsDir: File) = synchronized(lock) {
        val leftovers = packsDir.listFiles { f -> f.isDirectory }.orEmpty()
        for (dir in leftovers) {
            when {
                dir.name.startsWith(TEMP_PREFIX) -> dir.deleteRecursively()
                dir.name.startsWith(OLD_PREFIX) -> restoreOrDelete(dir, packsDir)
            }
        }
    }

    /** Runs [block] while no install or uninstall can change the packs folder (e.g. to copy a pack consistently). */
    fun <T> locked(block: () -> T): T = synchronized(lock, block)

    /**
     * Removes installed pack [id] (under the install lock, so it can't race an install): renamed to a `.tmp-*` folder
     * first, which [recoverStale] deletes if the process dies mid-delete. False when there was nothing to remove.
     */
    fun uninstall(packsDir: File, id: String): Boolean = synchronized(lock) {
        if (!PackManifest.isValidId(id)) return false
        val dir = File(packsDir, id)
        if (!dir.isDirectory) return false
        val doomed = File(packsDir, "$TEMP_PREFIX${UUID.randomUUID()}")
        val target = if (dir.renameTo(doomed)) doomed else dir
        target.deleteRecursively()
        !dir.exists()
    }

    private fun restoreOrDelete(old: File, packsDir: File) {
        val id = runCatching { PackManifest.parse(File(old, "manifest.json").readText()).id }.getOrNull()
        val target = id?.let { File(packsDir, it) }
        if (target == null || target.exists() || !old.renameTo(target)) old.deleteRecursively()
    }

    /**
     * What [install] reports for [e]: its own [InstallException]s, cancellation and fatal VM errors (other than a
     * stack overflow) pass through; anything else becomes an [InstallException]. Internal for tests.
     */
    internal fun installFailure(e: Throwable): Throwable = when (e) {
        is InstallException, is CancellationException -> e
        is StackOverflowError -> InstallException("The pack is nested too deeply to read", e)
        is VirtualMachineError -> e
        // Best effort: Android 14+ refuses unsafe names inside ZipInputStream; report them like our own check does.
        is ZipException ->
            if (e.message.orEmpty().contains(ANDROID_UNSAFE_PATH)) {
                InstallException("Unsafe zip entry: ${e.message}", e)
            } else {
                InstallException("Not a valid zip file: ${e.message}", e)
            }
        is IOException -> InstallException(e.message ?: "Couldn't read the pack", e)
        // ZipInputStream throws this for an entry name that isn't valid UTF-8.
        is IllegalArgumentException -> InstallException("A file name in the zip can't be read (${e.message})", e)
        else -> InstallException("Couldn't read the pack (${e.message ?: e.javaClass.simpleName})", e)
    }

    private fun installLocked(zipFile: File, packsDir: File, limits: Limits, replace: ReplacePolicy): PackManifest? {
        packsDir.mkdirs()
        recoverStale(packsDir)
        val temp = File(packsDir, "$TEMP_PREFIX${UUID.randomUUID()}")
        try {
            temp.mkdirs()
            zipFile.inputStream().use { extract(it, temp, limits) }
            val root = packRoot(temp)
            val pack = when (val result = PackLoader.load(root)) {
                is PackLoader.Result.Ok -> result.pack
                is PackLoader.Result.Failed -> refuse("${result.problem.file}: ${result.problem.message}")
            }
            val target = File(packsDir, pack.manifest.id)
            val existingDir = target.takeIf { it.isDirectory }
            val existing = existingDir?.let { dir ->
                runCatching { PackManifest.parse(File(dir, "manifest.json").readText()) }.getOrNull()
            }
            if (!replace.shouldReplace(existingDir, existing, root, pack.manifest)) return null
            swapIn(root, target)
            return pack.manifest
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun extract(input: InputStream, dest: File, limits: Limits) {
        val destRoot = dest.canonicalPath
        var entries = 0
        var total = 0L
        ZipInputStream(input).use { zis ->
            for (entry in generateSequence { zis.nextEntry }) {
                // Junk entries count too: they are inflated (to be skipped) like any other.
                if (++entries > limits.maxEntries) refuse("Too many files (more than ${limits.maxEntries})")
                total += extractEntry(zis, entry, dest, destRoot, limits, limits.maxTotalBytes - total)
            }
        }
    }

    /** Writes (or, for junk, skips) one entry; returns its inflated size, which counts toward the total either way. */
    private fun extractEntry(
        zis: ZipInputStream,
        entry: ZipEntry,
        dest: File,
        destRoot: String,
        limits: Limits,
        remaining: Long
    ): Long {
        val name = entry.name
        val out = File(dest, name)
        return when {
            isJunk(name) -> copyLimited(zis, Discard, name, limits.maxEntryBytes, remaining)
            !isSafeName(name) || !isInside(out, destRoot) -> refuse("Unsafe zip entry: $name")
            entry.isDirectory -> {
                out.mkdirs()
                0L
            }
            else -> {
                out.parentFile?.mkdirs()
                out.outputStream().use { copyLimited(zis, it, name, limits.maxEntryBytes, remaining) }
            }
        }
    }

    private fun isInside(file: File, root: String): Boolean {
        val resolved = file.canonicalPath
        return resolved == root || resolved.startsWith(root + File.separator)
    }

    /** Copies one entry, failing as soon as it passes [maxEntry] bytes or the [remaining] total allowance. */
    private fun copyLimited(
        input: InputStream,
        out: OutputStream,
        name: String,
        maxEntry: Long,
        remaining: Long
    ): Long {
        var written = 0L
        val buffer = ByteArray(COPY_BUFFER)
        var n = input.read(buffer)
        while (n >= 0) {
            written += n
            if (written > maxEntry) refuse("$name is too large (over ${maxEntry / 1024} KiB)")
            if (written > remaining) refuse("The pack is too large when unpacked")
            out.write(buffer, 0, n)
            n = input.read(buffer)
        }
        return written
    }

    /** Where skipped entries are inflated to (OutputStream.nullOutputStream() needs API 33). */
    private object Discard : OutputStream() {
        override fun write(b: Int) = Unit

        override fun write(b: ByteArray, off: Int, len: Int) = Unit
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
        val old = File(target.parentFile, "$OLD_PREFIX${UUID.randomUUID()}")
        val hadOld = target.exists()
        if (hadOld && !target.renameTo(old)) refuse("Couldn't replace the installed pack")
        if (!source.renameTo(target)) {
            if (hadOld) old.renameTo(target)
            refuse("Couldn't install the pack")
        }
        if (hadOld) old.deleteRecursively()
    }

    private fun refuse(message: String): Nothing = throw InstallException(message)
}
