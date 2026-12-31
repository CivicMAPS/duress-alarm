package com.civicmaps.duress.trial

import android.content.Context
import android.media.AudioManager
import androidx.core.content.edit

interface AlarmVolume {
    var level: Int
    val max: Int
    val min: Int
}

interface SavedVolume {
    var value: Int?
}

/** Changes the alarm volume and puts the tester's own level back, even after a crash. */
class VolumeGuard(private val volume: AlarmVolume, private val saved: SavedVolume) {
    fun raise() = change(volume.max)

    fun lower() = change(volume.min)

    private fun change(level: Int) {
        if (saved.value == null) saved.value = volume.level
        volume.level = level
    }

    fun restore() {
        val original = saved.value ?: return
        volume.level = original
        // Android 17 can ignore the change without an error, so keep the value until it takes.
        if (volume.level == original) saved.value = null
    }

    companion object {
        /** Each [name] remembers its own original level. */
        fun of(context: Context, name: String = "volume"): VolumeGuard {
            val audio = context.getSystemService(AudioManager::class.java)
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            return VolumeGuard(
                object : AlarmVolume {
                    override var level: Int
                        get() = audio.getStreamVolume(AudioManager.STREAM_ALARM)
                        set(value) = audio.setStreamVolume(AudioManager.STREAM_ALARM, value, 0)
                    override val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                    override val min = audio.getStreamMinVolume(AudioManager.STREAM_ALARM)
                },
                object : SavedVolume {
                    // commit: the value must reach the disk before the volume changes.
                    override var value: Int?
                        get() = if (prefs.contains("original")) prefs.getInt("original", 0) else null
                        set(value) = prefs.edit(commit = true) {
                            if (value == null) remove("original") else putInt("original", value)
                        }
                },
            )
        }
    }
}
