package com.kirbyletsgo.snesduo.packs

import android.content.Context
import android.util.Log
import com.kirbyletsgo.snesduo.companion.PackInstaller
import com.kirbyletsgo.snesduo.companion.PackManifest
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * The packs shipped in the APK (`assets/packs/<id>.zip`, built by `zip<Variant>BundledPacks`); see Decision 7 and
 * docs-packs/README.md. [installNewer] installs, per pack, inside [PackInstaller]'s lock:
 * - nothing installed and never deleted by the player: the bundled copy;
 * - deleted by the player (it was installed from the APK and its folder is gone): nothing, until [reinstall];
 * - the installed copy is the one last installed from the APK (same fingerprint as recorded in [stateFile]): the
 *   bundled copy when its content differs, so packs update without a version bump;
 * - otherwise (the player imported their own copy): the bundled copy only when its `version` is strictly newer.
 * The run is skipped when [versionCode] and every zip's SHA-256 match the last run and all recorded, not deleted packs
 * are still installed. Does file IO: call off the main thread. A bad zip is logged and skipped; the rest still install.
 */
class BundledPacks(
    private val names: () -> List<String>,
    private val open: (String) -> InputStream,
    private val packsDir: File,
    private val cacheDir: File,
    private val stateFile: File,
    private val versionCode: Long,
    private val fingerprint: (File) -> String? = { PackLibrary.fingerprintDir(it) }
) {
    /**
     * One run: ids installed, zip names that failed with why, whether the run was skipped as unchanged, and why the
     * state file couldn't be written (the installs still happened; the next start re-checks everything).
     */
    data class Result(
        val installed: List<String>,
        val failed: Map<String, String>,
        val skipped: Boolean = false,
        val stateError: String? = null
    )

    /** Runs under [STATE_LOCK], like [reinstall], so their read-modify-write of [stateFile] never interleave. */
    fun installNewer(): Result = synchronized(STATE_LOCK) { installNewerLocked() }

    private fun installNewerLocked(): Result {
        val failed = LinkedHashMap<String, String>()
        val zips = try {
            names().filter { it.endsWith(".zip") }.sorted()
        } catch (e: IOException) {
            failed[ASSET_DIR] = e.message ?: "unreadable"
            emptyList()
        }
        // Finish any interrupted swap first: a pack kept aside as `.old-*` must count as installed, not deleted.
        packsDir.mkdirs()
        PackInstaller.recoverStale(packsDir)
        val old = BundledState.read(stateFile)
        // A pack installed from the APK whose folder is gone was deleted by the player; one imported again isn't.
        val deleted = (old.deleted + old.installed.keys.filter { !File(packsDir, it).isDirectory })
            .filterNot { File(packsDir, it).isDirectory }
            .toSet()
        val copies = LinkedHashMap<String, File>()
        val digests = LinkedHashMap<String, String>()
        try {
            for (name in zips) {
                guard(name, failed) {
                    val (file, sha) = copy(name)
                    copies[name] = file
                    digests[name] = sha
                }
            }
            val unchanged = failed.isEmpty() &&
                old.versionCode == versionCode &&
                digests == old.zips &&
                deleted == old.deleted &&
                (old.installed.keys - deleted).all { File(packsDir, it).isDirectory }
            if (unchanged) return Result(emptyList(), emptyMap(), skipped = true)
            val installed = mutableListOf<String>()
            val fingerprints = HashMap(old.installed)
            for ((name, file) in copies) {
                guard(name, failed) {
                    installOne(file, old.installed, deleted, fingerprints)?.let { installed += it }
                }
            }
            val state = BundledState(versionCode, digests - failed.keys, fingerprints, deleted)
            return Result(installed, failed, stateError = writeState(state))
        } finally {
            copies.values.forEach { it.delete() }
            // Log is a stub in JVM tests; runCatching keeps logging from ever throwing.
            failed.forEach { (name, why) -> runCatching { Log.w(TAG, "Bundled pack $name not installed: $why") } }
        }
    }

    /**
     * Installs bundled pack [id] again after the player deleted it (from the pack chooser), whatever is installed.
     * Returns null on success, else why it failed.
     */
    fun reinstall(id: String): String? = synchronized(STATE_LOCK) { reinstallLocked(id) }

    private fun reinstallLocked(id: String): String? {
        if (!PackManifest.isValidId(id)) return "invalid pack id"
        val failed = LinkedHashMap<String, String>()
        var temp: File? = null
        try {
            guard(id, failed) {
                val file = copy("$id.zip").first.also { temp = it }
                val manifest = PackInstaller.installIf(file, packsDir) { _, _, _, incoming -> incoming.id == id }
                    ?: throw IOException("$id.zip holds another pack")
                val old = BundledState.read(stateFile)
                val fingerprints = old.installed + listOfNotNull(
                    fingerprint(File(packsDir, manifest.id))?.let { manifest.id to it }
                )
                writeState(old.copy(installed = fingerprints, deleted = old.deleted - id))
            }
        } finally {
            temp?.delete()
        }
        return failed[id]
    }

    /** Writes [state]; a failure is logged separately and returned (it never hides what was installed). */
    private fun writeState(state: BundledState): String? = try {
        BundledState.write(stateFile, state)
        null
    } catch (e: IOException) {
        val why = e.message ?: "couldn't write ${stateFile.name}"
        runCatching { Log.w(TAG, "Bundled pack state not saved: $why") }
        why
    }

    /** Runs [block] for zip [name]; any failure of that one zip is recorded and the others carry on. */
    // One bad zip (e.g. ZipInputStream's IllegalArgumentException) must not stop the rest.
    @Suppress("TooGenericExceptionCaught")
    private inline fun guard(name: String, failed: MutableMap<String, String>, block: () -> Unit) {
        try {
            block()
        } catch (e: IOException) {
            failed[name] = e.message ?: "unreadable"
        } catch (e: PackInstaller.InstallException) {
            failed[name] = e.message ?: "invalid"
        } catch (e: PackManifest.InvalidManifestException) {
            failed[name] = e.message ?: "invalid manifest"
        } catch (e: RuntimeException) {
            failed[name] = e.message ?: e.javaClass.simpleName
        }
    }

    /** Copies asset [name] to the cache; returns the copy and its SHA-256. The copy is removed if this fails. */
    private fun copy(name: String): Pair<File, String> {
        cacheDir.mkdirs()
        val temp = File.createTempFile("bundled", ".zip", cacheDir)
        var done = false
        try {
            val sha = copyHashed("$ASSET_DIR/$name", temp)
            done = true
            return temp to sha
        } finally {
            if (!done) temp.delete()
        }
    }

    /** Copies asset [path] to [to]; returns the bytes' SHA-256 in hex. */
    private fun copyHashed(path: String, to: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(open(path), digest).use { input -> to.outputStream().use { input.copyTo(it, COPY_BUFFER) } }
        return digest.digest().joinToString("") { String.format(Locale.ROOT, "%02x", it) }
    }

    /**
     * Installs [zip] when the rules above say so; records the new fingerprint; returns the id when installed. An
     * installed copy identical to the bundled one is adopted as bundled (its fingerprint recorded) even though nothing
     * is installed: an install whose state was never written (write failed, process died after the swap) must not
     * pass for the player's own copy forever.
     */
    private fun installOne(
        zip: File,
        lastBundled: Map<String, String>,
        deleted: Set<String>,
        fingerprints: MutableMap<String, String>
    ): String? {
        var adopted: Pair<String, String>? = null
        val manifest = PackInstaller.installIf(zip, packsDir) { existingDir, existing, incomingDir, incoming ->
            val installedPrint = existingDir?.let(fingerprint)
            val bundledPrint = fingerprint(incomingDir)
            when {
                incoming.id in deleted -> false // the player deleted it: only reinstall() brings it back
                existingDir == null || existing == null -> true
                installedPrint != null && installedPrint == bundledPrint -> {
                    adopted = incoming.id to installedPrint // already the bundled files: nothing to install
                    false
                }
                // The copy last installed from the APK, untouched: follow the APK.
                installedPrint != null && installedPrint == lastBundled[incoming.id] -> true
                else -> PackVersion.compare(incoming.version, existing.version) > 0 // the player's own copy
            }
        }
        if (manifest == null) {
            adopted?.let { (id, print) -> fingerprints[id] = print }
            return null
        }
        fingerprint(File(packsDir, manifest.id))?.let { fingerprints[manifest.id] = it }
        return manifest.id
    }

    companion object {
        const val ASSET_DIR = "packs"
        private const val TAG = "BundledPacks"
        private const val COPY_BUFFER = 64 * 1024

        /** One lock for every instance: AppGraph's install and a chooser's reinstall share [stateFile]. */
        private val STATE_LOCK = Any()

        fun fromAssets(context: Context, packsDir: File, cacheDir: File, stateFile: File) = BundledPacks(
            names = { context.assets.list(ASSET_DIR)?.toList().orEmpty() },
            open = { context.assets.open(it) },
            packsDir = packsDir,
            cacheDir = cacheDir,
            stateFile = stateFile,
            versionCode = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        )
    }
}
