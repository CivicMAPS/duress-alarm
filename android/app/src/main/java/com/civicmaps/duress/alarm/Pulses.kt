package com.civicmaps.duress.alarm

import android.content.Context
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager

/** What the officer in trouble feels. Never a sound. */
class Pulses(context: Context) {
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator

    /** One long buzz every 5 seconds until stopped. */
    fun notSent() = play(0, 1000, 4000, repeat = 0)
    fun sent() = play(0, 120, 120, 120)
    fun strong() = play(0, 700)
    fun stop() = vibrator.cancel()

    private fun play(vararg pattern: Long, repeat: Int = -1) = vibrator.vibrate(
        VibrationEffect.createWaveform(pattern, repeat), VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
    )
}
