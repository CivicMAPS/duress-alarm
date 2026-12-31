package com.civicmaps.duress.trial

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Siren and burst vibration. USAGE_ALARM is what lets it play from the background on Android 17. */
class Siren(context: Context, private val guard: VolumeGuard) {
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private var track: AudioTrack? = null

    val sounding get() = track != null

    fun start() {
        if (sounding) return
        guard.raise()
        val samples = sweep()
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
            .apply {
                write(samples, 0, samples.size)
                setLoopPoints(0, samples.size, -1)
                play()
            }
        vibrator.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 400, 200), 0),
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
        )
    }

    fun stop() {
        track?.run {
            stop()
            release()
        }
        track = null
        vibrator.cancel()
        guard.restore()
    }

    /** One second rising from 700 to 1500 Hz and back. */
    private fun sweep(): ShortArray {
        var phase = 0.0
        return ShortArray(SAMPLE_RATE) { i ->
            val rise = 1 - abs(2.0 * i / SAMPLE_RATE - 1)
            phase += 2 * PI * (700 + 800 * rise) / SAMPLE_RATE
            (sin(phase) * Short.MAX_VALUE * 0.95).toInt().toShort()
        }
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
    }
}
