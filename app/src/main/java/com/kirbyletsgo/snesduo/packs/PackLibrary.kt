package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.companion.JsonTree
import com.kirbyletsgo.snesduo.companion.LoadedPack
import com.kirbyletsgo.snesduo.companion.PackInstaller
import com.kirbyletsgo.snesduo.companion.PackLoader
import com.kirbyletsgo.snesduo.companion.PackManifest
import com.kirbyletsgo.snesduo.companion.PackProblem
import com.kirbyletsgo.snesduo.companion.PackStore
import com.kirbyletsgo.snesduo.companion.runtime.RuntimePack
import com.kirbyletsgo.snesduo.saves.AtomicFiles
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/** game_settings.packId value for "no companion for this game" (null means automatic). */
const val PACK_NONE = ""

/** The pack a game will show, ready to display and run. */
sealed interface PreparedPack {
    data object None : PreparedPack

    data class Problem(val packName: String, val problem: PackProblem) : PreparedPack

    /**
     * [runtime] is null for a pack without a script (a static layout). [pack] and [runtime] read the session's own
     * copy of the pack, whose [fingerprint] (see [PackLibrary.fingerprintDir]) is exactly the code that runs.
     */
    class Ready(val pack: LoadedPack, val runtime: RuntimePack?, val fingerprint: String? = null) : PreparedPack
}

/**
 * Installed packs ([packsDir]/<id>), their per-game store data ([dataDir]/<id>/<CRC32>.json), and imports (copied
 * through [cacheDir]). A game runs its own copy of its pack ([runDir]), taken when it's prepared, so importing or
 * deleting packs while it plays can't change the code, modules or images it uses. Does file IO: call off the main
 * thread.
 */
class PackLibrary(
    private val packsDir: File,
    private val dataDir: File,
    private val cacheDir: File,
    private val maxZipBytes: Long = 32L * 1024 * 1024,
    private val runDir: File = File(cacheDir, "running")
) {
    val store = PackStore(packsDir)

    fun resolve(choice: String?, crc32: Long, headerTitle: String): PackManifest? = when (choice) {
        null -> store.forGame(crc32, headerTitle).automatic
        PACK_NONE -> null
        // A chosen pack that was removed: automatic, which is also what the chooser shows as selected.
        else -> store.byId(choice) ?: store.forGame(crc32, headerTitle).automatic
    }

    /**
     * The pack [game] shows, read from a fresh copy (the previous game's copy is removed). A chosen pack that exists
     * but can't be read is a [PreparedPack.Problem]; one that's gone falls back to automatic; a pack that vanishes
     * while being copied is [PreparedPack.None].
     */
    fun prepare(game: CompanionGame): PreparedPack {
        brokenChoice(game.packChoice)?.let { return it }
        val manifest = resolve(game.packChoice, game.crc32, game.headerTitle) ?: return PreparedPack.None
        val copy = snapshot(manifest.id) ?: return PreparedPack.None
        return when (val result = PackLoader.load(copy)) {
            is PackLoader.Result.Failed -> PreparedPack.Problem(manifest.name, result.problem)
            is PackLoader.Result.Ok -> {
                val pack = result.pack
                val runtime = pack.script?.let { source ->
                    RuntimePack(
                        manifest.id,
                        pack.dir,
                        source,
                        manifest.tickHz,
                        game.cartMap,
                        readStore(manifest.id, game.crc32)
                    )
                }
                PreparedPack.Ready(pack, runtime, fingerprintDir(copy))
            }
        }
    }

    /** A chosen pack whose folder is there but whose manifest can't be read: its problem, not a silent fallback. */
    private fun brokenChoice(choice: String?): PreparedPack.Problem? {
        if (choice == null || choice == PACK_NONE || !PackManifest.isValidId(choice)) return null
        if (store.byId(choice) != null || !store.dir(choice).isDirectory) return null
        val failed = PackLoader.load(store.dir(choice)) as? PackLoader.Result.Failed ?: return null
        return PreparedPack.Problem(choice, failed.problem)
    }

    /**
     * Copies installed pack [packId] to a new folder under [runDir] (regular files only; symlinks are skipped),
     * removing earlier copies first. Runs under the install lock, so the pack can't change mid-copy. Null when the
     * pack is gone or can't be copied. Internal for tests.
     */
    internal fun snapshot(packId: String): File? = PackInstaller.locked {
        val source = store.dir(packId)
        if (!PackManifest.isValidId(packId) || !source.isDirectory) {
            null
        } else {
            runDir.listFiles()?.forEach { it.deleteRecursively() }
            val target = File(runDir, "$packId-${UUID.randomUUID()}")
            try {
                copyRegularFiles(source, target)
                target
            } catch (ignored: IOException) {
                target.deleteRecursively()
                null
            }
        }
    }

    private fun copyRegularFiles(source: File, target: File) {
        target.mkdirs()
        source.walkTopDown()
            .onEnter { it == source || !Files.isSymbolicLink(it.toPath()) }
            .filter { !Files.isSymbolicLink(it.toPath()) && it.isFile }
            .forEach { file -> file.copyTo(File(target, file.relativeTo(source).path)) }
    }

    /** Copies the zip [open] provides (at most [maxZipBytes]) and installs it; throws InstallException with why. */
    fun import(open: () -> InputStream?): PackManifest {
        cacheDir.mkdirs()
        val temp = File.createTempFile("import", ".zip", cacheDir)
        try {
            val input = open() ?: throw PackInstaller.InstallException("Couldn't open the file")
            input.use { copyCapped(it, temp) }
            return PackInstaller.install(temp, packsDir)
        } finally {
            temp.delete()
        }
    }

    /**
     * Identifies the installed files of pack [packId], so a consent answer is asked again once the pack changes. Null
     * when the pack isn't installed or can't be read. Like [PackStore.byId], first cleans up an interrupted install.
     */
    fun fingerprint(packId: String): String? {
        store.byId(packId) ?: return null
        return fingerprintDir(store.dir(packId))
    }

    /**
     * Deletes installed pack [packId]; its per-game store data stays (a re-import picks it up again). False if it
     * wasn't installed. Plan 5 records a deleted bundled pack here so it isn't reinstalled automatically.
     */
    fun delete(packId: String): Boolean = PackInstaller.uninstall(packsDir, packId)

    /** [packId] must be a valid pack id (they come from installed manifests), so the file stays inside [dataDir]. */
    fun storeFile(packId: String, crc32: Long): File {
        require(PackManifest.isValidId(packId)) { "Invalid pack id" }
        return File(dataDir, "$packId/${String.format(Locale.ROOT, "%08X", crc32)}.json")
    }

    fun readStore(packId: String, crc32: Long): Map<String, Any?> =
        runCatching { JsonTree.parseObject(storeFile(packId, crc32).readText()) }.getOrDefault(emptyMap())

    fun writeStore(packId: String, crc32: Long, json: String) {
        val file = storeFile(packId, crc32)
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, json.toByteArray())
    }

    private fun copyCapped(input: InputStream, out: File) {
        var total = 0L
        val buffer = ByteArray(COPY_BUFFER)
        out.outputStream().use { stream ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > maxZipBytes) {
                    throw PackInstaller.InstallException("The file is larger than ${maxZipBytes / (1024 * 1024)} MiB")
                }
                stream.write(buffer, 0, n)
            }
        }
    }

    internal companion object {
        private const val COPY_BUFFER = 64 * 1024

        /** Only the digest matters (OutputStream.nullOutputStream needs API 33). */
        private object Discard : OutputStream() {
            override fun write(b: Int) = Unit

            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }

        private fun writeEntry(out: DataOutputStream, path: String, file: File) {
            val pathBytes = path.toByteArray(Charsets.UTF_8)
            out.writeInt(pathBytes.size)
            out.write(pathBytes)
            out.writeLong(file.length())
            file.inputStream().use { it.copyTo(out, COPY_BUFFER) }
        }

        /**
         * SHA-256 over every regular file under [root] in path order: each path's UTF-8 length and bytes, then the
         * file's length and contents (length prefixes, so no two different folders hash the same input). Symbolic
         * links are skipped, never followed. Null if [root] isn't a folder or a file can't be read.
         */
        fun fingerprintDir(root: File): String? {
            if (!root.isDirectory || Files.isSymbolicLink(root.toPath())) return null
            val digest = MessageDigest.getInstance("SHA-256")
            return try {
                val files = root.walkTopDown()
                    .onEnter { it == root || !Files.isSymbolicLink(it.toPath()) }
                    .filter { !Files.isSymbolicLink(it.toPath()) && it.isFile }
                    .map { it.relativeTo(root).invariantSeparatorsPath to it }
                    .sortedBy { it.first }
                    .toList()
                DataOutputStream(DigestOutputStream(Discard, digest)).use { out ->
                    files.forEach { (path, file) -> writeEntry(out, path, file) }
                }
                digest.digest().joinToString("") { String.format(Locale.ROOT, "%02x", it) }
            } catch (ignored: IOException) {
                null // unreadable: no fingerprint, so no stored answer applies
            }
        }
    }
}
