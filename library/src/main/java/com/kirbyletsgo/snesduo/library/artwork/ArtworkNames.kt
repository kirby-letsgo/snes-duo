// Adapted from gba-duo (khumam, GPL v3).
package com.kirbyletsgo.snesduo.library.artwork

import java.text.Normalizer
import java.util.Locale

/** Names an artwork image might carry for a game. Pure JVM. */
object ArtworkNames {
    private val RETROARCH_FORBIDDEN = Regex("""[&*/:`<>?\\|"]""")
    private val MARKS = Regex("\\p{M}+")
    private val TAGS = Regex("""\s*[(\[][^)\]]*[)\]]""")

    /** The file name without its folders and extension. */
    fun stem(fileName: String): String {
        val name = fileName.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    /** RetroArch's thumbnail naming: characters it can't put in a file name become `_`. */
    fun retroArch(name: String): String = name.replace(RETROARCH_FORBIDDEN, "_")

    /** "Chrono Trigger (USA) [!]" → "Chrono Trigger". */
    fun withoutTags(name: String): String = name.replace(TAGS, "").trim()

    /** Lowercase letters and digits only, accents dropped, so punctuation and spacing don't matter. */
    fun normalize(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFD)
        .replace(MARKS, "")
        .lowercase(Locale.ROOT)
        .filter { it.isLetterOrDigit() }

    fun crcName(crc32: Long): String = "%08X".format(Locale.ROOT, crc32 and 0xFFFFFFFFL)

    /** Lowercase image stems that match these ROM file names exactly: each as is, then RetroArch-escaped. */
    fun exactCandidates(fileNames: List<String>): List<String> = fileNames.flatMap { name ->
        val stem = stem(name).lowercase(Locale.ROOT)
        listOf(stem, retroArch(stem))
    }.distinct()
}
