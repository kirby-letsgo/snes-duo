package com.kirbyletsgo.snesduo.companion

import java.io.File

/** The installed packs for one game: CRC matches, header-title matches ("may work"), and the rest. */
data class PackChoices(val exact: List<PackManifest>, val mayWork: List<PackManifest>, val others: List<PackManifest>) {
    /**
     * The pack shown when the player hasn't picked one: the first CRC match (by name); else the only header-title
     * match, which is usually another revision or region of the game it was made for; else none (several title
     * matches are too ambiguous: the player picks one).
     */
    val automatic: PackManifest? get() = exact.firstOrNull() ?: mayWork.singleOrNull()

    /** [automatic] is a title match: made for another version of the game, so it may not be accurate. */
    val automaticByTitle: Boolean get() = exact.isEmpty() && automatic != null
}

/**
 * Installed packs: one folder per pack id under [packsDir], each with a `manifest.json`. Folders starting with '.'
 * (installs in progress), unreadable manifests and folders not named after their manifest's id are skipped, so
 * [list] and [byId] agree. The first read also cleans up after an interrupted install
 * ([PackInstaller.recoverStale]). Does file IO: call off the main thread.
 */
class PackStore(private val packsDir: File) {
    private val recovery = lazy { if (packsDir.isDirectory) PackInstaller.recoverStale(packsDir) }

    fun list(): List<PackManifest> {
        recovery.value
        val dirs = packsDir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") } ?: return emptyList()
        return dirs.mapNotNull { dir -> read(dir)?.takeIf { it.id == dir.name } }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun byId(id: String): PackManifest? {
        if (!PackManifest.isValidId(id)) return null
        recovery.value
        return read(dir(id))?.takeIf { it.id == id }
    }

    /** Where pack [id] is (or would be) installed. Only call with a valid id. */
    fun dir(id: String): File = File(packsDir, id)

    fun forGame(crc32: Long, headerTitle: String): PackChoices {
        val byMatch = list().groupBy { it.match(crc32, headerTitle) }
        return PackChoices(
            exact = byMatch[PackMatch.CRC].orEmpty(),
            mayWork = byMatch[PackMatch.TITLE].orEmpty(),
            others = byMatch[PackMatch.NONE].orEmpty()
        )
    }

    private fun read(dir: File): PackManifest? =
        runCatching { PackManifest.parse(File(dir, "manifest.json").readText()) }.getOrNull()
}
