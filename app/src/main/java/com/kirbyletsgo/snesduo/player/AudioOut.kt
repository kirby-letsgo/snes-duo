package com.kirbyletsgo.snesduo.player

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import com.kirbyletsgo.snesduo.engine.NativeCore

/**
 * Streams the core's audio to the speaker at the device's native rate (low-latency path, no mixer
 * resampling). Call [pump] once per emulated frame on the emulation thread. Samples a non-blocking write
 * doesn't take are carried to the next call ([PcmCarry]); a track the audio server killed is rebuilt. Muted
 * (fast-forward), the core's audio is read and dropped and the speaker is paused and emptied; unmuting starts
 * again from a buffer primed with silence, so rate control starts from its target fill.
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

    private var track: AudioTrack = buildTrack()

    private val control = RateControl(sampleRate.toDouble(), targetFrames)
    private val scratch = ShortArray(SCRATCH_SAMPLES)
    private val carry = PcmCarry(CARRY_SAMPLES)
    private var written = 0L
    private var headBase = 0
    private var errorLogged = false
    private var muted = false
    private var paused = false
    private var primeOnResume = false
    private var pumpsSinceRebuild = REBUILD_MIN_PUMPS

    private fun buildTrack(): AudioTrack = AudioTrack.Builder()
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
        .also { t -> runCatching { t.setBufferSizeInFrames(t.bufferCapacityInFrames) } }

    fun start() {
        NativeCore.setOutputRate(sampleRate.toDouble())
        track.play()
        prime()
    }

    /** True while fast-forwarding: audio is dropped and the speaker silent. Unmuting starts from a primed buffer. */
    fun setMuted(mute: Boolean) {
        if (mute == muted) return
        muted = mute
        if (mute) {
            track.pause()
            track.flush()
            carry.clear()
        } else if (paused) {
            primeOnResume = true // the flushed track is empty
        } else {
            track.play()
            prime()
        }
    }

    fun pump() {
        pumpsSinceRebuild++
        var frames = NativeCore.readAudio(scratch)
        while (frames > 0) {
            if (!muted) write(frames * 2)
            // A short read means the core's queue is drained.
            frames = if (frames * 2 < scratch.size) 0 else NativeCore.readAudio(scratch)
        }
        if (!muted) NativeCore.setOutputRate(control.next(queued()))
    }

    fun pause() {
        paused = true
        if (!muted) track.pause()
    }

    /** Plays on from where [pause] stopped (re-primed only if unmuted while paused). Muted, it stays silent. */
    fun resume() {
        if (!paused) return
        paused = false
        if (muted) return
        track.play()
        if (primeOnResume) prime()
        primeOnResume = false
    }

    fun release() {
        track.stop()
        track.release()
    }

    /** Starts counting afresh and fills the speaker to its target with silence. */
    private fun prime() {
        restartCount()
        carry.clear()
        val silence = ShortArray(targetFrames * 2)
        val accepted = track.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
        if (accepted > 0) written += accepted / 2
    }

    private fun write(samples: Int) {
        val result = carry.write(scratch, samples) { data, offset, length ->
            track.write(data, offset, length, AudioTrack.WRITE_NON_BLOCKING)
        }
        when {
            result >= 0 -> written += result / 2
            result == AudioTrack.ERROR_DEAD_OBJECT -> rebuild()
            else -> logWriteError(result)
        }
    }

    /**
     * The audio server dropped our track (e.g. the output device changed): open a new one and carry on. At most once
     * every [REBUILD_MIN_PUMPS] frames, so a server that keeps killing tracks costs some silence, not a rebuild loop.
     */
    private fun rebuild() {
        if (pumpsSinceRebuild < REBUILD_MIN_PUMPS) {
            carry.clear()
            return
        }
        pumpsSinceRebuild = 0
        Log.w(TAG, "AudioTrack died; reopening")
        runCatching { track.release() }
        track = buildTrack()
        if (!muted && !paused) track.play()
        prime()
        primeOnResume = false
    }

    private fun restartCount() {
        headBase = track.playbackHeadPosition
        written = 0
    }

    /** Frames written but not yet played. The head is a wrapping 32-bit count. */
    private fun queued(): Long {
        val played = (track.playbackHeadPosition - headBase).toLong() and 0xFFFFFFFFL
        if (played > written + sampleRate) {
            // The head counter was reset behind our back; resynchronise.
            restartCount()
            return 0
        }
        if (written - played > track.bufferCapacityInFrames + sampleRate / 10) {
            // Head went backwards (reset to 0 with headBase already 0, or a 32-bit wrap); resynchronise.
            restartCount()
            return 0
        }
        return (written - played).coerceAtLeast(0)
    }

    private fun logWriteError(code: Int) {
        if (errorLogged) return
        errorLogged = true
        Log.w(TAG, "AudioTrack.write failed: $code")
    }

    private companion object {
        const val TAG = "AudioOut"
        const val MIN_RATE = 22_050
        const val MAX_RATE = 96_000
        const val FALLBACK_RATE = 48_000
        const val TARGET_MS = 40
        const val BYTES_PER_FRAME = 4
        const val SCRATCH_SAMPLES = 8192
        const val CARRY_SAMPLES = 8192
        const val REBUILD_MIN_PUMPS = 60
    }
}
