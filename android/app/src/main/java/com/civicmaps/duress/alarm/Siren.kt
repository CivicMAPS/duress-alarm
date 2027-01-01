package com.civicmaps.duress.alarm

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Siren and burst vibration. USAGE_ALARM is what lets it play from the background on Android 17. */
class Siren(context: Context) {
    private val guard = VolumeGuard.of(context)
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private var track: AudioTrack? = null
    private var stoppedAt: Long? = null
    var sounding = false
        private set

    /** True also just after it stops, while the officer may still be pressing volume down to quieten it. */
    val lately get() = sounding || stoppedAt?.let { SystemClock.uptimeMillis() - it < 3_000 } ?: false

    fun start() {
        if (sounding) return
        sounding = true
        // If one part fails, the others must still warn the officer.
        attempt { vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 200), 0), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)) }
        attempt(guard::raise)
        attempt { track = play(sweep()) }
    }

    fun stop() {
        if (!sounding) return
        sounding = false
        stoppedAt = SystemClock.uptimeMillis()
        vibrator.cancel()
        attempt { track?.release() }
        track = null
        restoreVolume()
    }

    /** Also after a crash. Android 17 allows it only while a foreground service runs. */
    fun restoreVolume() = attempt(guard::restore)

    private fun play(samples: ShortArray) = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        .setAudioFormat(
            AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
        )
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build().apply {
            write(samples, 0, samples.size)
            setLoopPoints(0, samples.size, -1)
            play()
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

    @SuppressLint("LogNotTimber")
    private fun attempt(step: () -> Unit) {
        try {
            step()
        } catch (e: RuntimeException) {
            Log.w("Duress", "siren: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
    }
}
