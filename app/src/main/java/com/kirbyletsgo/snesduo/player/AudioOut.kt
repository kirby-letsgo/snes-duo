package com.kirbyletsgo.snesduo.player

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.kirbyletsgo.snesduo.engine.NativeCore

/**
 * Streams the core's audio to the speaker at the device's native rate (low-latency path, no mixer
 * resampling). Call [pump] once per emulated frame on the emulation thread.
 */
class AudioOut {
    private val sampleRate: Int = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
        .takeIf { it in MIN_RATE..MAX_RATE } ?: FALLBACK_RATE

    private val minBufferFrames = AudioTrack.getMinBufferSize(
        sampleRate,
        AudioFormat.CHANNEL_OUT_STEREO,
        AudioFormat.ENCODING_PCM_16BIT
    ).coerceAtLeast(0) / BYTES_PER_FRAME

    private val targetFrames = maxOf(minBufferFrames, sampleRate * TARGET_MS / 1000)

    private val track = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        ).setAudioFormat(
            AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
        ).setBufferSizeInBytes(maxOf(minBufferFrames * 2, targetFrames * 3) * BYTES_PER_FRAME)
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()

    private val control = RateControl(sampleRate.toDouble(), targetFrames)
    private val scratch = ShortArray(SCRATCH_SAMPLES)
    private var written = 0L
    private var headBase = 0

    fun start() {
        NativeCore.setOutputRate(sampleRate.toDouble())
        track.play()
        restartCount()
    }

    fun pump() {
        var frames = NativeCore.readAudio(scratch)
        while (frames > 0) {
            val samples = track.write(scratch, 0, frames * 2, AudioTrack.WRITE_NON_BLOCKING)
            if (samples > 0) written += samples / 2
            // A short read means the core's queue is drained.
            frames = if (frames * 2 < scratch.size) 0 else NativeCore.readAudio(scratch)
        }
        NativeCore.setOutputRate(control.next(queued()))
    }

    fun pause() = track.pause()

    fun resume() {
        track.flush()
        track.play()
        restartCount()
    }

    fun release() {
        track.stop()
        track.release()
    }

    private fun restartCount() {
        headBase = track.playbackHeadPosition
        written = 0
    }

    /** Frames written but not yet played. The head is a wrapping 32-bit count. */
    private fun queued(): Long {
        val played = (track.playbackHeadPosition - headBase).toLong() and 0xFFFFFFFFL
        return (written - played).coerceAtLeast(0)
    }

    private companion object {
        const val MIN_RATE = 22_050
        const val MAX_RATE = 96_000
        const val FALLBACK_RATE = 48_000
        const val TARGET_MS = 40
        const val BYTES_PER_FRAME = 4
        const val SCRATCH_SAMPLES = 8192
    }
}
