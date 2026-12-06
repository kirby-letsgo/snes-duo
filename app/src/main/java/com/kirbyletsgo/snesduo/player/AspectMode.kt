package com.kirbyletsgo.snesduo.player

/**
 * Picture shape. [FOUR_THREE] is how a TV showed it; [PIXEL_PERFECT] keeps square pixels
 * (8:7 for 224 lines); [STRETCH] fills the screen.
 */
enum class AspectMode(val ratio: Float?, val label: String) {
    FOUR_THREE(4f / 3f, "4:3"),
    PIXEL_PERFECT(null, "8:7 (pixel-perfect)"),
    STRETCH(null, "Stretch");

    /** The next mode, for cycling in the quick menu. */
    fun next(): AspectMode = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromName(name: String?): AspectMode? = entries.firstOrNull { it.name == name }
    }
}
