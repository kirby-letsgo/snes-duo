package com.kirbyletsgo.snesduo.player

/**
 * Picture shape. [FOUR_THREE] is how a TV showed it; [PIXEL_PERFECT] keeps square pixels
 * (8:7 for 224 lines); [STRETCH] fills the screen.
 */
enum class AspectMode(val ratio: Float?) {
    FOUR_THREE(4f / 3f),
    PIXEL_PERFECT(null),
    STRETCH(null),
}
