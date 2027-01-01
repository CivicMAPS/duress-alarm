package com.civicmaps.duress.alarm

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.civicmaps.duress.MainActivity
import com.civicmaps.duress.duress
import com.civicmaps.duress.live.Notices

/** The alarms this officer still has to answer, newest first. Empty while the officer has their own. */
fun unanswered(state: DeskState): List<Alarm> =
    if (state.own != null) emptyList() else state.others.filter { it.active && !it.responding && it.id !in state.telling }

fun shouldSound(state: DeskState) = unanswered(state).isNotEmpty()

/** Siren, vibration and a banner or full screen until every colleague's alarm is answered or over. Main thread only. [onBanner] is told how much of the top of the screen the banner covers. */
class Alerter(private val context: Context, private val desk: AlarmDesk, onBanner: (Int) -> Unit = {}) {
    private val siren = Siren(context)
    private val banner = AlarmBanner(context, Overlays(context), onBanner) {
        desk.acknowledge(it.id)
        MainActivity.open(context, it.id)
    }
    private val handler = Handler(Looper.getMainLooper())
    private var waiting = emptyList<Alarm>()

    /** Put in a pocket with the banner showing, the phone needs the locked screen too. */
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = fullScreen()
    }

    init {
        siren.restoreVolume()
        // One left by a crash. If its alarm is still active, it comes back with the siren.
        Notices.cancel(context, Notices.ALARM)
    }

    val sounding get() = siren.lately

    fun show(state: DeskState) {
        val before = waiting
        waiting = unanswered(state)
        if (waiting.isEmpty()) {
            if (before.isNotEmpty() || state.own != null) quiet()
            return
        }
        if (before.isEmpty()) {
            handler.removeCallbacksAndMessages(null) // The end of a siren test.
            siren.start()
            context.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        }
        // Behind a lock the banner is hidden, and it is there as soon as the phone is unlocked.
        val seen = banner.show(waiting.first(), waiting.size - 1)
        val fresh = waiting.any { a -> before.none { it.id == a.id } }
        if (!inUse()) {
            if (fresh) fullScreen() else Notices.alarm(context, waiting.first(), waiting.size - 1)
        } else if (!seen) {
            Notices.alarm(context, waiting.first(), waiting.size - 1)
        }
    }

    /** On this phone only, for 3 seconds. Nothing when there is a real alarm. */
    fun test() {
        if (waiting.isNotEmpty() || desk.state.value.own != null || siren.sounding) return
        siren.start()
        handler.postDelayed(siren::stop, TEST_MS)
    }

    fun stop() {
        waiting = emptyList()
        quiet()
    }

    private fun quiet() {
        handler.removeCallbacksAndMessages(null)
        siren.stop()
        banner.hide()
        Notices.cancel(context, Notices.ALARM)
        try {
            context.unregisterReceiver(screenOff)
        } catch (_: IllegalArgumentException) {
            // It was not listening.
        }
    }

    private fun inUse() = context.getSystemService(PowerManager::class.java).isInteractive && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun fullScreen() {
        val alarm = waiting.firstOrNull() ?: return
        Notices.alarm(context, alarm, waiting.size - 1)
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(::openIfMissing, OPEN_AFTER_MS)
    }

    /** Seen in the phone trial: Android can leave the full screen out. "Appear on top" lets the app open it. */
    @SuppressLint("LogNotTimber")
    private fun openIfMissing() {
        if (waiting.isEmpty() || inUse() || LockedAlarmActivity.showing) return
        try {
            context.startActivity(Intent(context, LockedAlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: RuntimeException) {
            Log.w("Duress", "full screen refused: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TEST_MS = 3_000L
        const val OPEN_AFTER_MS = 1_500L
    }
}

/** "Acknowledge and respond" on the notification. */
class AcknowledgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(ID)?.let(context.duress.desk::acknowledge)
    }

    companion object {
        const val ID = "id"
    }
}
