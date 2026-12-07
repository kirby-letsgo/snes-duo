package com.kirbyletsgo.snesduo.companion

import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** How a pack fits a game: its headerless ROM CRC32 is listed, only its header title, or neither. */
enum class PackMatch { CRC, TITLE, NONE }

/**
 * A companion pack's `manifest.json`: gba-duo pack format 3 with SNES matching. `match.crc32` lists headerless ROM
 * CRC32s (8 hex digits); `match.title` lists internal header titles, offered as "may work" when no CRC matches.
 * `writes` (optional, needs the `memory-write` permission) names the `actions.*` that may change game memory: only
 * those ask the player and make the safety save, and the others' writes are always refused. Without it every action
 * may write. An unknown permission, a malformed `match` or `writes`, or a path leaving the pack makes the manifest
 * invalid. Pure: no Android.
 */
data class PackManifest(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val permissions: Set<String>,
    val crc32s: List<Long>,
    val titles: List<String>,
    val tickHz: Int,
    val layoutFile: String,
    val styleFiles: List<String>,
    val scriptFile: String?,
    val screen: PackScreen,
    /** The actions that may write (`writes`); null when the manifest doesn't say, so every action may. */
    val writeActions: Set<String>? = null
) {
    /** The pack asks to change game memory from its actions (still needs the setting and the player's yes). */
    val canWriteMemory: Boolean get() = MEMORY_WRITE in permissions

    /** Whether `actions.[action]` may change game memory (still subject to the setting and the player's yes). */
    fun mayWrite(action: String): Boolean = canWriteMemory && (writeActions == null || action in writeActions)

    /**
     * How this pack fits a game. [crc32] is the headerless ROM's CRC32 as the unsigned value `java.util.zip.CRC32`
     * returns (0..0xFFFFFFFF), never a sign-extended Int.
     */
    fun match(crc32: Long, headerTitle: String): PackMatch {
        if (crc32 in crc32s) return PackMatch.CRC
        val title = normalizeTitle(headerTitle)
        return if (title.isNotEmpty() && titles.any { normalizeTitle(it) == title }) PackMatch.TITLE else PackMatch.NONE
    }

    class InvalidManifestException(message: String, cause: Throwable? = null) : Exception(message, cause)

    companion object {
        const val FORMAT_VERSION = 3
        const val MEMORY_WRITE = "memory-write"
        const val DEFAULT_TICK_HZ = 10
        val TICK_HZ = 1..30

        /** Every permission a manifest may ask for; anything else is refused so a typo can't pass silently. */
        val PERMISSIONS = setOf(MEMORY_WRITE)

        private val ID = Regex("^[a-z0-9-]{1,64}$")
        private val CRC = Regex("^[0-9A-Fa-f]{8}$")
        private val SPACES = Regex("\\s+")
        private val ACTION = Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$")
        private const val MAX_MATCH_ENTRIES = 64
        private const val MAX_WRITE_ACTIONS = 64

        fun isValidId(id: String): Boolean = ID.matches(id)

        /** Header titles compare upper-case, trimmed, with runs of spaces collapsed. */
        fun normalizeTitle(title: String): String = title.trim().replace(SPACES, " ").uppercase(Locale.ROOT)

        fun parse(json: String): PackManifest {
            val root = try {
                JSONObject(json)
            } catch (e: JSONException) {
                throw InvalidManifestException("Malformed JSON: ${e.message}", e)
            }
            val format = root.opt("formatVersion")
            if (format !is Int || format != FORMAT_VERSION) {
                invalid("formatVersion must be $FORMAT_VERSION (was ${format ?: "missing"})")
            }
            val id = root.optString("id", "")
            if (!isValidId(id)) invalid("'id' must be 1-64 characters of a-z, 0-9 and '-'")
            val permissions = strings(root, "permissions", "permissions").toSet()
            val unknown = permissions - PERMISSIONS
            if (unknown.isNotEmpty()) invalid("Unknown permission ${unknown.joinToString()}")
            val match = root.opt("match") as? JSONObject ?: invalid("'match' must be an object")
            val (crcs, titles) = parseMatch(match)
            return PackManifest(
                id = id,
                name = root.optString("name", "").ifBlank { id },
                version = root.optString("version", "").ifBlank { "0.0.0" },
                author = root.optString("author", ""),
                permissions = permissions,
                crc32s = crcs,
                titles = titles,
                tickHz = tickHz(root),
                layoutFile = safePath(optionalString(root, "layout")?.ifBlank { null } ?: "layout.json", "layout"),
                styleFiles = strings(root, "styles", "styles").map { safePath(it, "styles") },
                scriptFile = optionalString(root, "script")?.ifBlank { null }?.let { safePath(it, "script") },
                screen = PackScreen.parse(root.optJSONObject("screen")),
                writeActions = writeActions(root, permissions)
            )
        }

        /** `writes`: action names (Lua identifiers), only with the memory-write permission; null when absent. */
        private fun writeActions(root: JSONObject, permissions: Set<String>): Set<String>? {
            if (!root.has("writes")) return null
            if (MEMORY_WRITE !in permissions) invalid("'writes' needs the $MEMORY_WRITE permission")
            val names = strings(root, "writes", "writes")
            names.firstOrNull { !ACTION.matches(it) }?.let { invalid("writes: '$it' is not an action name") }
            if (names.size > MAX_WRITE_ACTIONS) invalid("'writes' lists at most $MAX_WRITE_ACTIONS actions")
            return names.toSet()
        }

        /** `match`'s CRC32s and header titles: at least one entry, at most [MAX_MATCH_ENTRIES] of each. */
        private fun parseMatch(match: JSONObject): Pair<List<Long>, List<String>> {
            val crcs = strings(match, "crc32", "match.crc32").map { text ->
                if (!CRC.matches(text)) invalid("match.crc32: '$text' is not 8 hex digits")
                text.toLong(16)
            }
            val titles = strings(match, "title", "match.title")
            if (crcs.isEmpty() && titles.isEmpty()) invalid("'match' needs a non-empty crc32 or title list")
            if (crcs.size > MAX_MATCH_ENTRIES || titles.size > MAX_MATCH_ENTRIES) {
                invalid("'match' lists at most $MAX_MATCH_ENTRIES CRCs and titles")
            }
            return crcs to titles
        }

        /** `tickHz` if present must be a number; clamped to [TICK_HZ]. */
        private fun tickHz(root: JSONObject): Int {
            val value = root.opt("tickHz") ?: return DEFAULT_TICK_HZ
            if (value !is Number) invalid("tickHz must be a number")
            return value.toInt().coerceIn(TICK_HZ)
        }

        /** An optional string field; anything but a string under [key] is an error. */
        private fun optionalString(root: JSONObject, key: String): String? {
            val value = root.opt(key) ?: return null
            return value as? String ?: invalid("'$key' must be a string")
        }

        /** An optional list of strings; anything else under [key] is an error naming [label]. */
        private fun strings(obj: JSONObject, key: String, label: String): List<String> {
            val value = obj.opt(key) ?: return emptyList()
            if (value !is JSONArray) invalid("$label must be a list of strings")
            return (0 until value.length()).map { i ->
                value.get(i) as? String ?: invalid("$label must be a list of strings")
            }
        }

        /** A non-empty relative path inside the pack: no leading '/', no '\', no '..' segment. */
        private fun safePath(path: String, label: String): String {
            val bad =
                path.isBlank() ||
                    path.startsWith("/") ||
                    '\\' in path ||
                    path.split('/').any { it == ".." } ||
                    '\u0000' in path
            if (bad) invalid("$label: '$path' must be a path inside the pack")
            return path
        }

        private fun invalid(message: String): Nothing = throw InvalidManifestException(message)
    }
}
