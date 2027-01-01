package com.civicmaps.duress.alarm

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.civicmaps.duress.R
import com.civicmaps.duress.location.Coming
import com.civicmaps.duress.location.OLD_MS
import com.civicmaps.duress.location.distance
import com.civicmaps.duress.location.minutes

/**
 * Both ways to raise an alarm, and what the officer then sees and feels: no sound, no red and nothing
 * flashing, which could give them away. [siren] is true while volume presses are meant for a siren. Main thread only.
 */
class Raising(private val context: Context, private val desk: AlarmDesk, private val siren: () -> Boolean = { false }, private val open: () -> Unit) {
    private val overlays = Overlays(context)
    private val popup = Popup(context, overlays, open)
    private val pulses = Pulses(context)
    private val handler = Handler(Looper.getMainLooper())
    private val button = SosButton(context, overlays, onHold = { if (!desk.raise(Trigger.Button)) open() }, onTap = ::tapped)
    internal val keys = VolumeKeys(context, ignore = { siren() || shouldSound(desk.state.value) }) { desk.raise(Trigger.Volume) }
    private var before: Own? = null
    private var announced = emptySet<String>()

    /** The number of the one responder now being announced, until their arrival time is added. */
    private var placing: String? = null

    /** May be called again at any time, such as after a setting or the screen changed. */
    fun start() {
        button.show()
        keys.start()
    }

    fun below(px: Int) = button.below(px)

    fun stop() {
        quiet()
        before = null
        button.face(Face.Ready)
        button.hide()
        keys.stop()
    }

    private fun tapped() {
        if (desk.state.value.own != null) open() else Toast.makeText(context, "Hold for SOS", Toast.LENGTH_SHORT).show()
    }

    fun show(state: DeskState) {
        val was = before
        val own = state.own
        before = own
        when (own) {
            is Own.Sending -> {
                button.face(Face.Sending)
                if (own == was) return
                quiet()
                announced = emptySet()
                // Most alarms are answered sooner, and then there is nothing to warn about.
                handler.postDelayed({
                    pulses.notSent()
                    popup.show(R.drawable.ic_refresh_cw, "Not sent yet", "Still trying. Use your radio if you can.")
                }, WARN_AFTER_MS)
            }
            is Own.Active -> active(own, was)
            is Own.Cancelling -> {
                // Help may be needed again before it gets through.
                button.face(Face.Ready)
                if (own != was) quiet()
            }
            null -> {
                button.face(Face.Ready)
                if (was == null) return
                quiet()
                val ended = state.ended ?: return
                val title = when {
                    ended.outcome == Outcome.ClosedByAdministrator -> "An administrator closed your alarm"
                    ended.endedBy == null -> "Your alarm has ended"
                    else -> return
                }
                pulses.strong()
                popup.show(R.drawable.ic_info, title, "Hold the SOS button if you still need help.", 15_000)
            }
        }
    }

    private fun active(own: Own.Active, was: Own?) {
        val responders = own.alarm.responders
        button.face(if (responders.isEmpty()) Face.Sent else Face.Coming, responders.size)
        val fresh = responders.filter { it.number !in announced }
        val unheard = own.alarm.otherPhones == 0 && responders.isEmpty()
        announced = responders.map { it.number }.toSet()
        if (was is Own.Sending) quiet()
        when {
            was == null -> {} // Already running when the app started, so nothing here is news.
            fresh.isNotEmpty() -> {
                pulses.strong()
                popup.show(R.drawable.ic_navigation, fresh.joinToString { "${it.lastName} ${it.number}" } + if (fresh.size == 1) " is responding" else " are responding", TAP, 7_000)
                placing = fresh.singleOrNull()?.number
            }
            was is Own.Sending -> {
                pulses.sent()
                if (unheard) popup.show(R.drawable.ic_info, "Sent, but no other phone can sound", "Use your radio.", 15_000)
            }
            unheard && (was as? Own.Active)?.alarm?.otherPhones != 0 -> {
                pulses.strong()
                popup.show(R.drawable.ic_info, "No other phone can sound your alarm", "Use your radio.", 15_000)
            }
        }
    }

    /** How far away each responder is, by number. It comes a little after the news that they are responding, and the minutes after that. */
    fun distances(coming: Map<String, Coming>) {
        val at = coming[placing ?: return] ?: return
        if (SystemClock.elapsedRealtime() - at.at > OLD_MS) return
        if (placing in announced) popup.say("${at.way?.let { minutes(it.seconds) } ?: distance(at.metres)} away. $TAP")
        if (at.way != null) placing = null
    }

    private fun quiet() {
        placing = null
        handler.removeCallbacksAndMessages(null)
        pulses.stop()
        popup.hide()
    }

    private companion object {
        const val WARN_AFTER_MS = 1_500L
        const val TAP = "Tap to see who is coming."
    }
}
