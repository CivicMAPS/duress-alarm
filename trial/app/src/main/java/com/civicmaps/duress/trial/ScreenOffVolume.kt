package com.civicmaps.duress.trial

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock

/**
 * Experiment: while the screen is off, poses as a remote media player so Android hands it the
 * volume keys. Each press is passed on to the music volume.
 */
class ScreenOffVolume(private val context: Context, private val onTriple: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val detector = TriplePressDetector()
    private var session: MediaSession? = null
    private var enabled = false
    private var held = false

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) open() else close()
        }
    }

    fun enable() {
        if (enabled) return
        enabled = true
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }
        context.registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED)
        context.trialLog("screen-off method on")
    }

    fun disable() {
        if (!enabled) return
        enabled = false
        context.unregisterReceiver(screen)
        close()
        context.trialLog("screen-off method off")
    }

    private fun open() {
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
        context.trialLog("screen-off method listening")
    }

    private fun close() {
        session?.release()
        session = null
        held = false
        detector.reset()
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
        if (repeat == 0) context.trialLog("volume down seen (screen-off method)")
        if (detector.onDown(SystemClock.uptimeMillis(), repeat)) onTriple()
    }
}
