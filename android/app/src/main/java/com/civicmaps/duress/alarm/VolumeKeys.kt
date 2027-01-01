package com.civicmaps.duress.alarm

import android.content.Context
import android.media.AudioManager
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock

/**
 * Poses as a remote media player, so that Android hands it the volume keys, screen on or off, with no
 * special permission. Each press is passed on to the music volume. Another app that starts playing
 * media takes the keys instead. While [ignore] is true, presses are not counted.
 */
class VolumeKeys(private val context: Context, private val ignore: () -> Boolean, private val onTriple: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val detector = TriplePressDetector()
    private var session: MediaSession? = null
    private var held = false

    fun start() {
        if (session != null) return
        session = MediaSession(context, "duress").apply {
            setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build())
            setPlaybackToRemote(object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
                override fun onAdjustVolume(direction: Int) = onKey(direction)
            })
            // Without a callback Android never calls onAdjustVolume.
            setCallback(object : MediaSession.Callback() {})
            isActive = true
        }
    }

    fun stop() {
        session?.release()
        session = null
        held = false
        detector.reset()
    }

    /** Android sends -1 or 1 while a key is down, repeated if it is held, then 0 when it is let go. */
    internal fun onKey(direction: Int) {
        if (direction == 0) {
            held = false
            return
        }
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
        val again = held
        held = direction < 0
        if (direction > 0 || ignore()) return detector.reset()
        if (!again && detector.onDown(SystemClock.uptimeMillis())) onTriple()
    }
}
