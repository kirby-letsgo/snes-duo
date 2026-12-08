package com.kirbyletsgo.snesduo.companion

/** A small ARGB bitmap built from pack data (an atlas sprite, a `cells` grid). Pure, no Android. */
class PixelImage(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0 && argb.size == width * height) { "argb must hold width x height pixels" }
    }

    operator fun get(x: Int, y: Int): Int = argb[y * width + x]

    override fun equals(other: Any?): Boolean =
        other is PixelImage && other.width == width && other.height == height && other.argb.contentEquals(argb)

    override fun hashCode(): Int = 31 * (31 * width + height) + argb.contentHashCode()
}
