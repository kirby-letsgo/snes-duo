package com.kirbyletsgo.snesduo.companion

import com.kirbyletsgo.snesduo.companion.style.CssValues
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * A pack's pixel-art sheet, `assets/<name>.atlas.json`: original icons drawn as text, so a pack ships no image files
 * (and nothing ripped from a game).
 *
 * ```json
 * { "palette": { ".": "transparent", "r": "#f83838" },
 *   "sprites": { "heart": [".r.r.", "rrrrr", ".rrr.", "..r.."] } }
 * ```
 *
 * Palette keys are single characters mapped to CSS colours. A sprite is a list of equally long rows, 1-64 pixels
 * each way, using only palette characters. Layouts show one with `atlas:<name>#<sprite>`. A pack has at most
 * [MAX_ATLASES] sheets of at most [MAX_FILE_BYTES] each, with at most [MAX_PIXELS] sprite pixels in all, so a
 * hostile pack is a problem card, never an out-of-memory crash. Pure, no Android.
 */
class PixelAtlas private constructor(val sprites: Map<String, PixelImage>) {
    /** Sprite pixels in this sheet (counted against [MAX_PIXELS]). */
    val pixels: Int = sprites.values.sumOf { it.width * it.height }

    class InvalidAtlasException(message: String) : Exception(message)

    companion object {
        const val SUFFIX = ".atlas.json"
        const val MAX_SIDE = 64
        const val MAX_SPRITES = 256
        const val MAX_ATLASES = 8
        const val MAX_FILE_BYTES = 256 * 1024
        const val MAX_PIXELS = 256 * 1024
        private val NAME = Regex("^[a-z0-9-]{1,32}$")

        /** Atlas and sprite names: 1-32 of a-z, 0-9 and '-'. */
        fun isValidName(name: String): Boolean = NAME.matches(name)

        /** Parses a sheet whose sprites may use at most [pixelBudget] pixels in all. */
        fun parse(json: String, pixelBudget: Int = MAX_PIXELS): PixelAtlas {
            val root = try {
                JSONObject(json)
            } catch (e: JSONException) {
                invalid("Malformed JSON: ${e.message}")
            }
            val palette = palette(root.opt("palette") as? JSONObject ?: invalid("'palette' must be an object"))
            val sprites = root.opt("sprites") as? JSONObject ?: invalid("'sprites' must be an object")
            if (sprites.length() == 0) invalid("'sprites' is empty")
            if (sprites.length() > MAX_SPRITES) invalid("at most $MAX_SPRITES sprites")
            val parsed = LinkedHashMap<String, PixelImage>()
            var left = pixelBudget
            for (name in sprites.keys().asSequence().sorted()) {
                if (!isValidName(name)) invalid("sprite name '$name' must be 1-32 of a-z, 0-9 and '-'")
                val sprite = sprite(name, sprites.get(name), palette)
                left -= sprite.width * sprite.height
                if (left < 0) invalid("sprites use more than $MAX_PIXELS pixels in all (atlases together)")
                parsed[name] = sprite
            }
            return PixelAtlas(parsed)
        }

        private fun palette(obj: JSONObject): Map<Char, Int> {
            val out = HashMap<Char, Int>()
            for (key in obj.keys()) {
                if (key.length != 1) invalid("palette key '$key' must be one character")
                val value = obj.get(key) as? String ?: invalid("palette '$key' must be a colour string")
                out[key[0]] = CssValues.color(value) ?: invalid("palette '$key': '$value' is not a colour")
            }
            if (out.isEmpty()) invalid("'palette' is empty")
            return out
        }

        private fun sprite(name: String, value: Any?, palette: Map<Char, Int>): PixelImage {
            val rows = value as? JSONArray ?: invalid("sprite '$name' must be a list of rows")
            val height = rows.length()
            if (height !in 1..MAX_SIDE) invalid("sprite '$name' must have 1-$MAX_SIDE rows")
            val lines = (0 until height).map { rows.get(it) as? String ?: invalid("sprite '$name': rows are strings") }
            val width = lines[0].length
            if (width !in 1..MAX_SIDE) invalid("sprite '$name' rows must be 1-$MAX_SIDE pixels long")
            val argb = IntArray(width * height)
            lines.forEachIndexed { y, line ->
                if (line.length != width) invalid("sprite '$name' row ${y + 1} is ${line.length} long, not $width")
                line.forEachIndexed { x, c ->
                    argb[y * width + x] =
                        palette[c] ?: invalid("sprite '$name' row ${y + 1}: '$c' isn't in the palette")
                }
            }
            return PixelImage(width, height, argb)
        }

        private fun invalid(message: String): Nothing = throw InvalidAtlasException(message)
    }
}

/** `atlas:<name>#<sprite>` image sources. */
object AtlasRef {
    const val PREFIX = "atlas:"

    /** (atlas name, sprite name), or null when [src] isn't a well-formed atlas reference. */
    fun parse(src: String): Pair<String, String>? {
        if (!src.startsWith(PREFIX)) return null
        val parts = src.removePrefix(PREFIX).split('#')
        if (parts.size != 2 || !PixelAtlas.isValidName(parts[0]) || !PixelAtlas.isValidName(parts[1])) return null
        return parts[0] to parts[1]
    }
}
