package com.kirbyletsgo.snesduo.packs

import com.kirbyletsgo.snesduo.saves.AtomicFiles
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the last bundled install did, kept in `filesDir/bundled-packs.json`:
 * - [versionCode]: the app version that ran it;
 * - [zips]: SHA-256 per bundled zip name that was handled (failed ones are left out, so they are retried);
 * - [installed]: per pack id, the fingerprint (`PackLibrary.fingerprintDir`) of the copy last installed from the APK;
 * - [deleted]: bundled pack ids the player deleted; they stay deleted until reinstalled from the chooser
 *   ([BundledPacks.reinstall]) or imported again.
 */
data class BundledState(
    val versionCode: Long,
    val zips: Map<String, String>,
    val installed: Map<String, String>,
    val deleted: Set<String> = emptySet()
) {
    fun toJson(): String = JSONObject()
        .put("versionCode", versionCode)
        .put("zips", JSONObject(zips))
        .put("installed", JSONObject(installed))
        .put("deleted", JSONArray(deleted.sorted()))
        .toString()

    companion object {
        val EMPTY = BundledState(-1L, emptyMap(), emptyMap())

        /** The stored state, or [EMPTY] when the file is missing or unreadable. */
        fun read(file: File): BundledState = runCatching {
            val root = JSONObject(file.readText())
            val deleted = root.optJSONArray("deleted")
            BundledState(
                root.getLong("versionCode"),
                strings(root.getJSONObject("zips")),
                strings(root.getJSONObject("installed")),
                deleted?.let { array -> (0 until array.length()).map { array.getString(it) }.toSet() }.orEmpty()
            )
        }.getOrDefault(EMPTY)

        /** Writes [state] atomically; throws IOException when it can't. */
        fun write(file: File, state: BundledState) {
            file.parentFile?.mkdirs()
            AtomicFiles.write(file, state.toJson().toByteArray())
        }

        private fun strings(obj: JSONObject): Map<String, String> =
            obj.keys().asSequence().associateWith { obj.getString(it) }
    }
}
