package com.kirbyletsgo.snesduo.player

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.util.Log
import com.kirbyletsgo.snesduo.engine.NativeCore

/**
 * Streams the core's audio to the speaker at the device's native rate (low-latency path, no mixer
 * resampling). Call [pump] once per emulated frame. Samples a non-blocking write doesn't take are carried to the
 * next call ([PcmCarry]); a track the audio server killed is rebuilt, at the output's current native rate (the
 * output device may have changed). If a rebuild fails, the game keeps running silently (core audio is drained and
 * dropped) and the rebuild is retried. Muted (fast-forward), the core's audio is read and dropped and the speaker is
 * paused and emptied; unmuting starts again from a buffer primed with silence, so rate control starts from its
 * target fill.
 *
 * Emulation thread only: every method, including [setMuted], [pause] and [resume], must be called from the thread
 * that calls [pump]. Construction throws if the first track can't be opened (the player reports it).
 */
class AudioOut {
    private var sampleRate = nativeRate()
    private var targetFrames = targetFramesFor(sampleRate)
    private var control = RateControl(sampleRate.toDouble(), targetFrames)

    /** Null while a rebuild has failed: pump drains and drops core audio until a retry succeeds. */
    private var track: AudioTrack? = openTrack()

    private val scratch = ShortArray(SCRATCH_SAMPLES)
    private val carry = PcmCarry(CARRY_SAMPLES)
    private var written = 0L
    private var headBase = 0
    private var errorLogged = false
    private var rebuildFailureLogged = false
    private var muted = false
    private var paused = false
    private var primeOnResume = false
    private var pumpsSinceRebuild = REBUILD_MIN_PUMPS

    fun start() {
        NativeCore.setOutputRate(sampleRate.toDouble())
        track?.play()
        prime()
    }

    /**
     * True while fast-forwarding: audio is dropped and the speaker silent. Unmuting starts from a primed buffer
     * (on [resume] if currently paused). Emulation thread only.
     */
    fun setMuted(mute: Boolean) {
        if (mute == muted) return
        muted = mute
        if (mute) {
            track?.pause()
            track?.flush()
            carry.clear()
            primeOnResume = false
        } else if (paused) {
            primeOnResume = true // the flushed track is empty
        } else {
            track?.play()
            prime()
        }
    }

    fun pump() {
        if (pumpsSinceRebuild < REBUILD_MIN_PUMPS) pumpsSinceRebuild++
        if (track == null) rebuild()
        var frames = NativeCore.readAudio(scratch)
        while (frames > 0) {
            if (!muted && track != null) write(frames * 2)
            // A short read means the core's queue is drained.
            frames = if (frames * 2 < scratch.size) 0 else NativeCore.readAudio(scratch)
        }
        val t = track
        if (!muted && t != null) NativeCore.setOutputRate(control.next(queued(t)))
    }

    /** Pauses the speaker (the game is paused). Emulation thread only. */
    fun pause() {
        paused = true
        if (!muted) track?.pause()
    }

    /**
     * Plays on from where [pause] stopped (re-primed only if unmuted while paused). Muted, it stays silent.
     * Emulation thread only.
     */
    fun resume() {
        if (!paused) return
        paused = false
        if (muted) return
        track?.play()
        if (primeOnResume) prime()
    }

    fun release() {
        val t = track ?: return
        track = null
        try {
            t.stop()
        } finally {
            t.release()
        }
    }

    /** Starts counting afresh and fills the speaker to its target with silence. */
    private fun prime() {
        primeOnResume = false
        carry.clear()
        val t = track ?: return
        restartCount(t)
        val silence = ShortArray(targetFrames * 2)
        val accepted = t.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
        if (accepted > 0) written += accepted / 2
    }

    private fun write(samples: Int) {
        val t = track ?: return
        val result = carry.write(scratch, samples) { data, offset, length ->
            t.write(data, offset, length, AudioTrack.WRITE_NON_BLOCKING)
        }
        when {
            result >= 0 -> written += result / 2
            result == AudioTrack.ERROR_DEAD_OBJECT -> rebuild()
            else -> logWriteError(result)
        }
    }

    /**
     * The audio server dropped our track (e.g. the output device changed), or an earlier rebuild failed: open a new
     * one at the output's current native rate and carry on. At most once every [REBUILD_MIN_PUMPS] frames, so a server
     * that keeps killing tracks costs some silence, not a rebuild loop. Never throws: on failure there is no track
     * (silence) until a later retry works.
     */
    private fun rebuild() {
        carry.clear()
        if (pumpsSinceRebuild < REBUILD_MIN_PUMPS) return
        pumpsSinceRebuild = 0
        track?.let { old ->
            Log.w(TAG, "AudioTrack died; reopening")
            runCatching { old.release() }
        }
        track = null
        val rate = runCatching { nativeRate() }.getOrDefault(sampleRate)
        val fresh = runCatching { openTrack(rate) }.getOrNull()
        if (fresh == null) {
            if (!rebuildFailureLogged) Log.w(TAG, "Couldn't reopen the AudioTrack; retrying, silent meanwhile")
            rebuildFailureLogged = true
            return
        }
        rebuildFailureLogged = false
        if (rate != sampleRate) {
            sampleRate = rate
            targetFrames = targetFramesFor(rate)
            control = RateControl(rate.toDouble(), targetFrames)
        }
        NativeCore.setOutputRate(sampleRate.toDouble())
        track = fresh
        // Only pump() gets here, so never while paused. Muted, setMuted(false) plays and primes it later.
        if (!muted) {
            fresh.play()
            prime()
        }
    }

    private fun restartCount(t: AudioTrack) {
        headBase = t.playbackHeadPosition
        written = 0
    }

    /** Frames written but not yet played. The head is a wrapping 32-bit count. */
    private fun queued(t: AudioTrack): Long {
        val played = (t.playbackHeadPosition - headBase).toLong() and 0xFFFFFFFFL
        if (played > written + sampleRate) {
            // The head counter was reset behind our back; resynchronise.
            restartCount(t)
            return 0
        }
        if (written - played > t.bufferCapacityInFrames + sampleRate / 10) {
            // Head went backwards (reset to 0 with headBase already 0, or a 32-bit wrap); resynchronise.
            restartCount(t)
            return 0
        }
        return (written - played).coerceAtLeast(0)
    }

    private fun logWriteError(code: Int) {
        if (errorLogged) return
        errorLogged = true
        Log.w(TAG, "AudioTrack.write failed: $code")
    }

    private fun openTrack(rate: Int = sampleRate): AudioTrack {
        val minFrames = minBufferFrames(rate)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            ).setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            ).setBufferSizeInBytes(maxOf(minFrames * 2, targetFramesFor(rate) * 3) * BYTES_PER_FRAME)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (t.state != AudioTrack.STATE_INITIALIZED) {
            t.release()
            error("AudioTrack not initialised")
        }
        runCatching { t.setBufferSizeInFrames(t.bufferCapacityInFrames) }
        return t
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

        fun nativeRate(): Int = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
            .takeIf { it in MIN_RATE..MAX_RATE } ?: FALLBACK_RATE

        fun minBufferFrames(rate: Int): Int = AudioTrack.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(0) / BYTES_PER_FRAME

        fun targetFramesFor(rate: Int): Int = maxOf(minBufferFrames(rate), rate * TARGET_MS / 1000)
    }
}
