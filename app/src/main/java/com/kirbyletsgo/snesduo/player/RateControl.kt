package com.kirbyletsgo.snesduo.player

/**
 * Keeps the speaker's queue near [targetFrames]. The game is paced by the system clock and the speaker
 * by its own, so without this the queue drifts until it overflows (lag) or empties (crackle).
 * Returns the rate to resample to: more output frames when the queue is short, fewer when long,
 * never more than [maxDrift] (0.5%, inaudible) from [nominal].
 */
class RateControl(
    private val nominal: Double,
    private val targetFrames: Int,
    private val maxDrift: Double = 0.005,
) {
    fun next(queuedFrames: Long): Double {
        val error = (targetFrames - queuedFrames).toDouble() / targetFrames
        val adjust = (error * maxDrift).coerceIn(-maxDrift, maxDrift)
        return nominal * (1 + adjust)
    }
}
