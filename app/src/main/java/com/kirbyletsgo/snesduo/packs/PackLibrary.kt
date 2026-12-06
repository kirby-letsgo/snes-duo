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
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/** game_settings.packId value for "no companion for this game" (null means automatic). */
const val PACK_NONE = ""

/** The pack a game will show, ready to display and run. */
sealed interface PreparedPack {
    data object None : PreparedPack

    data class Problem(val packName: String, val problem: PackProblem) : PreparedPack

    /** [runtime] is null for a pack without a script (a static layout). */
    class Ready(val pack: LoadedPack, val runtime: RuntimePack?) : PreparedPack
}

/**
 * Installed packs ([packsDir]/<id>), their per-game store data ([dataDir]/<id>/<CRC32>.json), and imports (copied
 * through [cacheDir]). Does file IO: call off the main thread.
 */
class PackLibrary(
    private val packsDir: File,
    private val dataDir: File,
    private val cacheDir: File,
    private val maxZipBytes: Long = 32L * 1024 * 1024
) {
    val store = PackStore(packsDir)

    fun resolve(choice: String?, crc32: Long, headerTitle: String): PackManifest? = when (choice) {
        null -> store.forGame(crc32, headerTitle).automatic
        PACK_NONE -> null
        else -> store.byId(choice) // a chosen pack that was removed: no pack (the chooser shows Automatic)
    }

    fun prepare(game: CompanionGame): PreparedPack {
        val manifest = resolve(game.packChoice, game.crc32, game.headerTitle) ?: return PreparedPack.None
        return when (val result = PackLoader.load(store.dir(manifest.id))) {
            is PackLoader.Result.Failed -> PreparedPack.Problem(manifest.name, result.problem)
            is PackLoader.Result.Ok -> {
                val pack = result.pack
                val runtime = pack.scriptSource?.let { source ->
                    RuntimePack(
                        manifest.id,
                        pack.dir,
                        source,
                        manifest.tickHz,
                        game.cartMap,
                        readStore(manifest.id, game.crc32)
                    )
                }
                PreparedPack.Ready(pack, runtime)
            }
        }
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
     * Identifies the installed files of pack [packId] (SHA-256 over every file's relative path and bytes, in path
     * order), so a consent answer is asked again once the pack changes. Null when the pack isn't installed.
     */
    fun fingerprint(packId: String): String? {
        if (!PackManifest.isValidId(packId)) return null
        val root = store.dir(packId)
        if (!root.isDirectory) return null
        val digest = MessageDigest.getInstance("SHA-256")
        root.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath to it }
            .sortedBy { it.first }
            .forEach { (path, file) ->
                digest.update(path.toByteArray())
                digest.update(0)
                digest.update(file.readBytes())
                digest.update(0)
            }
        return digest.digest().joinToString("") { String.format(Locale.ROOT, "%02x", it) }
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

    private companion object {
        const val COPY_BUFFER = 64 * 1024
    }
}
