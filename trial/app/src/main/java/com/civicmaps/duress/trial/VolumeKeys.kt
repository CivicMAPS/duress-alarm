package com.civicmaps.duress.trial

import android.content.Context
import android.media.AudioManager
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock

/**
 * Poses as a remote media player so Android hands it the volume keys, screen on or off, with no
 * special permission. Each press is passed on to the music volume. Another app that starts
 * playing media takes the keys instead.
 */
class VolumeKeys(private val context: Context, private val onTriple: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val detector = TriplePressDetector()
    private var session: MediaSession? = null
    private var held = false

    fun enable() {
        if (session != null) return
        session = MediaSession(context, "duress-trial").apply {
            setPlaybackState(
                PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0, 1f).build(),
            )
            setPlaybackToRemote(
                object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
                    override fun onAdjustVolume(direction: Int) = onKey(direction)
                },
            )
            // Without a callback Android never calls onAdjustVolume.
            setCallback(object : MediaSession.Callback() {})
            isActive = true
        }
        context.trialLog("volume keys on")
    }

    fun disable() {
        val open = session ?: return
        open.release()
        session = null
        held = false
        detector.reset()
        context.trialLog("volume keys off")
    }

    /** Android sends -1 or 1 while a key is down, repeating if held, then 0 on release. */
    private fun onKey(direction: Int) {
        if (direction == 0) {
            held = false
            return
        }
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0)
        if (direction > 0) return detector.reset()
        val repeat = if (held) 1 else 0
        held = true
        if (repeat == 0) context.trialLog("volume down seen")
        if (detector.onDown(SystemClock.uptimeMillis(), repeat)) onTriple()
    }
}
