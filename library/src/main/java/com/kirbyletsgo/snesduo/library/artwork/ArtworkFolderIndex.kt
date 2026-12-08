// Adapted from gba-duo (khumam, GPL v3).
package com.kirbyletsgo.snesduo.library.artwork

import java.util.Locale

/** An image in the artwork folder: the folders above it (from the folder's root), its file name, its URI. */
data class ArtworkImage(val dirs: List<String>, val fileName: String, val uri: String) {
    val stem: String get() = ArtworkNames.stem(fileName)
}

/**
 * The images in an artwork folder another frontend filled (RetroArch `Named_Boxarts`, ES-DE `covers`, or a folder of
 * images named after the ROMs), indexed once by stem and by normalised title so a whole library matches cheaply.
 * Images in media folders that aren't covers (screenshots, logos…) are never used. Pure JVM.
 */
class ArtworkFolderIndex(images: List<ArtworkImage>) {
    private val usable = images
        .filter { image -> isImageName(image.fileName) && image.dirs.none { it.lowercase(Locale.ROOT) in OTHER_MEDIA } }
        .sortedBy { (it.dirs + it.fileName).joinToString("/") }
    private val byStem = usable.groupBy { it.stem.lowercase(Locale.ROOT) }
    private val byTitle = usable.groupBy { ArtworkNames.normalize(ArtworkNames.withoutTags(it.stem)) }

    /**
     * The image for a ROM (spec §8 order): by file name ([fileNames]: a zip's own name and the ROM's name inside it,
     * or just the ROM's), then by [headerTitle] (tags like "(USA)" ignored; only when exactly one image has it), then
     * by CRC32 (`1B8A9625.png`). Among images with the same name, the first by path wins.
     */
    fun match(fileNames: List<String>, headerTitle: String, crc32: Long): ArtworkImage? {
        val byName = ArtworkNames.exactCandidates(fileNames).firstNotNullOfOrNull { byStem[it]?.first() }
        val title = ArtworkNames.normalize(headerTitle)
        val byHeader = if (title.isEmpty()) null else byTitle[title]?.singleOrNull()
        return byName ?: byHeader ?: byStem[ArtworkNames.crcName(crc32).lowercase(Locale.ROOT)]?.first()
    }

    companion object {
        /** Deepest folder level listed below the artwork folder. */
        const val MAX_DEPTH = 4
        private val EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")
        private val OTHER_MEDIA = setOf(
            "screenshots", "titlescreens", "named_snaps", "named_titles", "marquees", "wheel", "logo", "logos",
            "screenshot", "fanart", "videos", "manuals", "backcovers", "miximages", "physicalmedia", "3dboxes"
        )

        fun isImageName(name: String): Boolean = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in EXTENSIONS
    }
}
