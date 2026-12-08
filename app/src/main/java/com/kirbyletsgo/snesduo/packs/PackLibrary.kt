package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.companion.JsonTree
import com.kirbyletsgo.snesduo.companion.LoadedPack
import com.kirbyletsgo.snesduo.companion.PackChoices
import com.kirbyletsgo.snesduo.companion.PackInstaller
import com.kirbyletsgo.snesduo.companion.PackLoader
import com.kirbyletsgo.snesduo.companion.PackManifest
import com.kirbyletsgo.snesduo.companion.PackMatch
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
import java.nio.file.Path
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
    class Ready(
        val pack: LoadedPack,
        val runtime: RuntimePack?,
        val fingerprint: String?,
        /** The session's copy: hand it to [PackLibrary.release] when the session no longer uses it. */
        val copy: File,
        /** Picked automatically by header title only: made for another version of the game. */
        val byTitle: Boolean = false
    ) : PreparedPack
}

/**
 * Installed packs ([packsDir]/<id>), their per-game store data ([dataDir]/<id>/<CRC32>.json), and imports (copied
 * through [cacheDir]). A game runs its own copy of its pack ([runDir]), taken when it's prepared, so importing or
 * deleting packs while it plays can't change the code, modules or images it uses. Does file IO: call off the main
 * thread.
 */
@Suppress("LongParameterList") // all but the first three have defaults: test seams and the bundled-install hooks
class PackLibrary(
    private val packsDir: File,
    private val dataDir: File,
    private val cacheDir: File,
    private val maxZipBytes: Long = 32L * 1024 * 1024,
    private val runDir: File = File(cacheDir, "running"),
    /** Puts one file of a copy in place; a test seam (default [linkOrCopy]). */
    private val placeFile: (from: File, to: File) -> Unit = { from, to -> linkOrCopy(from, to) },
    /** Blocks until the bundled-pack install (if any) has finished, so no read sees a folder mid-swap. */
    private val awaitBundled: () -> Unit = {},
    /** Reinstalls a deleted bundled pack (`BundledPacks.reinstall`); null on success, else why not. */
    private val bundledReinstall: (String) -> String? = { "no bundled packs" }
) {
    /** Copies sessions still use; [sweep] leaves them alone. Guarded by the install lock. */
    private val live = HashSet<File>()

    private val store = PackStore(packsDir)

    /** The installed packs for a game (CRC matches, "may work", the rest), after the bundled install. */
    fun choicesFor(crc32: Long, headerTitle: String): PackChoices {
        awaitBundled()
        return store.forGame(crc32, headerTitle)
    }

    /** An installed pack's manifest; null when it isn't installed. Waits for the bundled install. */
    fun byId(id: String): PackManifest? {
        awaitBundled()
        return store.byId(id)
    }

    /** Brings back a bundled pack the player deleted, after the startup install has finished. Off the main thread. */
    fun reinstallBundled(id: String): String? {
        awaitBundled()
        return bundledReinstall(id)
    }

    fun resolve(choice: String?, crc32: Long, headerTitle: String): PackManifest? {
        awaitBundled()
        return when (choice) {
            null -> store.forGame(crc32, headerTitle).automatic
            PACK_NONE -> null
            // A chosen pack that was removed: automatic, which is also what the chooser shows as selected.
            else -> store.byId(choice) ?: store.forGame(crc32, headerTitle).automatic
        }
    }

    /**
     * The pack [game] shows, read from a fresh copy that's live until [release]d. A chosen pack that exists but can't
     * be read is a [PreparedPack.Problem]; one that's gone falls back to automatic; a pack that vanishes before it's
     * copied is [PreparedPack.None]; a copy that fails (disk full) is a Problem saying so. Everything after the copy
     * (id, name, tickHz, script) comes from the copy's own manifest.
     */
    fun prepare(game: CompanionGame): PreparedPack {
        awaitBundled()
        brokenChoice(game.packChoice)?.let { return it }
        val chosen = resolve(game.packChoice, game.crc32, game.headerTitle) ?: return PreparedPack.None
        // A pick the player didn't make (automatic, or a chosen pack that's gone) that only matches by title.
        val pickedByPlayer = game.packChoice?.let { it != PACK_NONE && store.byId(it) != null } == true
        val byTitle = !pickedByPlayer && chosen.match(game.crc32, game.headerTitle) == PackMatch.TITLE
        return when (val snapshot = snapshot(chosen.id)) {
            Snapshot.Gone -> PreparedPack.None
            is Snapshot.Failed ->
                PreparedPack.Problem(chosen.name, PackProblem("", "Couldn't prepare the pack: ${snapshot.reason}"))
            is Snapshot.Copied -> loadCopy(snapshot.dir, chosen.name, game, byTitle)
        }
    }

    private fun loadCopy(copy: File, name: String, game: CompanionGame, byTitle: Boolean): PreparedPack =
        when (val result = PackLoader.load(copy)) {
            is PackLoader.Result.Failed -> {
                release(copy)
                PreparedPack.Problem(name, result.problem)
            }
            is PackLoader.Result.Ok -> {
                val pack = result.pack
                val manifest = pack.manifest
                val runtime = pack.script?.let { source ->
                    RuntimePack(
                        manifest.id,
                        pack.dir,
                        source,
                        manifest.tickHz,
                        game.cartMap,
                        readStore(manifest.id, game.crc32),
                        manifest.writeActions
                    )
                }
                PreparedPack.Ready(pack, runtime, fingerprintDir(copy), copy, byTitle)
            }
        }

    /** A session is done with [copy]; the next [sweep] (or prepare) deletes it. Any thread; calling twice is fine. */
    fun release(copy: File) {
        PackInstaller.locked { live.remove(copy) }
    }

    /** Deletes every copy no session uses. Call once at app start (none are live then), off the main thread. */
    fun sweep() {
        PackInstaller.locked { sweepLocked() }
    }

    private fun sweepLocked() {
        runDir.listFiles()?.filter { it !in live }?.forEach { it.deleteRecursively() }
    }

    /** A chosen pack whose folder is there but whose manifest can't be read: its problem, not a silent fallback. */
    private fun brokenChoice(choice: String?): PreparedPack.Problem? {
        if (choice == null || choice == PACK_NONE || !PackManifest.isValidId(choice)) return null
        if (store.byId(choice) != null || !store.dir(choice).isDirectory) return null
        val failed = PackLoader.load(store.dir(choice)) as? PackLoader.Result.Failed ?: return null
        return PreparedPack.Problem(choice, failed.problem)
    }

    /** What [snapshot] made. */
    internal sealed interface Snapshot {
        data class Copied(val dir: File) : Snapshot

        data object Gone : Snapshot

        data class Failed(val reason: String) : Snapshot
    }

    /**
     * Copies installed pack [packId] to a new live folder under [runDir] (regular files only, hard-linked where
     * possible; symlinks are skipped) after sweeping copies no session uses. Runs under the install lock, so the pack
     * can't change mid-copy; installs and deletes only rename folders, so hard links keep the copy's files as they
     * were. Internal for tests.
     */
    internal fun snapshot(packId: String): Snapshot = PackInstaller.locked {
        val source = store.dir(packId)
        if (!PackManifest.isValidId(packId) || !source.isDirectory) {
            Snapshot.Gone
        } else {
            sweepLocked()
            val target = File(runDir, "$packId-${UUID.randomUUID()}")
            try {
                copyRegularFiles(source, target)
                live += target
                Snapshot.Copied(target)
            } catch (e: IOException) {
                target.deleteRecursively()
                Snapshot.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun copyRegularFiles(source: File, target: File) {
        if (!target.mkdirs()) throw IOException("Couldn't create $target")
        source.walkTopDown()
            .onEnter { it == source || !Files.isSymbolicLink(it.toPath()) }
            .filter { !Files.isSymbolicLink(it.toPath()) && it.isFile }
            .forEach { file ->
                val to = File(target, file.relativeTo(source).path)
                to.parentFile?.mkdirs()
                placeFile(file, to)
            }
    }

    /** Copies the zip [open] provides (at most [maxZipBytes]) and installs it; throws InstallException with why. */
    fun import(open: () -> InputStream?): PackManifest {
        awaitBundled()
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
        awaitBundled()
        store.byId(packId) ?: return null
        return fingerprintDir(store.dir(packId))
    }

    /**
     * Deletes installed pack [packId]; its per-game store data stays (a re-import picks it up again). False if it
     * wasn't installed. A deleted bundled pack is then recorded by the next `BundledPacks.installNewer` run, so it
     * isn't reinstalled automatically ([reinstallBundled] brings it back).
     */
    fun delete(packId: String): Boolean {
        awaitBundled()
        return PackInstaller.uninstall(packsDir, packId)
    }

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

        /** Hard-links [to] to [from] ([link]), or copies it when linking isn't possible (another filesystem). */
        fun linkOrCopy(
            from: File,
            to: File,
            link: (link: Path, existing: Path) -> Unit = { l, e -> Files.createLink(l, e) }
        ) {
            try {
                link(to.toPath(), from.toPath())
            } catch (ignored: IOException) {
                from.copyTo(to)
            } catch (ignored: UnsupportedOperationException) {
                from.copyTo(to)
            }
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
