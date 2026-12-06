package com.kirbyletsgo.snesduo.player

import kotlin.math.floor
import kotlin.math.roundToInt

/** Where the picture goes on the surface, in pixels (GL viewport; centred, so y is symmetric). */
data class Viewport(val x: Int, val y: Int, val width: Int, val height: Int)

object ScreenFit {
    /** A frame's base SNES size: hi-res (512 wide) and interlaced (448/478 lines) frames count at half size. */
    fun baseSize(videoWidth: Int, videoHeight: Int): Pair<Int, Int> =
        (if (videoWidth >= 512) videoWidth / 2 else videoWidth) to
            (if (videoHeight >= 448) videoHeight / 2 else videoHeight)

    fun viewport(
        surfaceWidth: Int,
        surfaceHeight: Int,
        videoWidth: Int,
        videoHeight: Int,
        aspect: AspectMode,
        integer: Boolean
    ): Viewport {
        if (aspect == AspectMode.STRETCH) return Viewport(0, 0, surfaceWidth, surfaceHeight)
        val (baseW, baseH) = baseSize(videoWidth, videoHeight)
        if (minOf(baseW, baseH, surfaceWidth, surfaceHeight) <= 0) {
            return Viewport(0, 0, maxOf(surfaceWidth, 0), maxOf(surfaceHeight, 0))
        }
        val shape = aspect.ratio ?: (baseW.toFloat() / baseH)
        val (w, h) = when {
            integer -> {
                val k = maxOf(1, minOf(surfaceHeight / baseH, floor(surfaceWidth / (baseH * shape)).toInt()))
                val height = baseH * k
                (height * shape).roundToInt() to height
            }
            surfaceWidth / shape <= surfaceHeight -> surfaceWidth to (surfaceWidth / shape).roundToInt()
            else -> (surfaceHeight * shape).roundToInt() to surfaceHeight
        }
        // Negative x/y (picture larger than the surface in integer mode) is intentional: glViewport crops, centred.
        return Viewport((surfaceWidth - w) / 2, (surfaceHeight - h) / 2, w, h)
    }
}
