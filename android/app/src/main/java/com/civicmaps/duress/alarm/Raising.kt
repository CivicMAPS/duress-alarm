package com.civicmaps.duress.alarm

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.civicmaps.duress.R

/**
 * Both ways to raise an alarm, and what the officer then sees and feels: no sound, no red and nothing
 * flashing, which could give them away. Main thread only.
 */
class Raising(private val context: Context, private val desk: AlarmDesk, private val open: () -> Unit) {
    private val overlays = Overlays(context)
    private val popup = Popup(context, overlays, open)
    private val pulses = Pulses(context)
    private val handler = Handler(Looper.getMainLooper())
    private val button = SosButton(context, overlays, onHold = { if (!desk.raise(Trigger.Button)) open() }, onTap = ::tapped)
    internal val keys = VolumeKeys(context, ignore = { shouldSound(desk.state.value) }) { desk.raise(Trigger.Volume) }
    private var before: Own? = null
    private var announced = emptySet<String>()

    /** May be called again at any time, such as after a setting or the screen changed. */
    fun start() {
        button.show()
        keys.start()
    }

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
                button.face(Face.Sending)
                if (own != was) quiet()
            }
            null -> {
                button.face(Face.Ready)
                if (was == null) return
                quiet()
                if (state.ended?.outcome != Outcome.ClosedByAdministrator) return
                pulses.strong()
                popup.show(R.drawable.ic_info, "An administrator closed your alarm", "Hold the SOS button if you still need help.", 15_000)
            }
        }
    }

    private fun active(own: Own.Active, was: Own?) {
        val responders = own.alarm.responders
        button.face(if (responders.isEmpty()) Face.Sent else Face.Coming, responders.size)
        val fresh = responders.filter { it.number !in announced }
        announced = responders.map { it.number }.toSet()
        if (was is Own.Sending) quiet()
        when {
            was == null -> {} // Already running when the app started, so nothing here is news.
            fresh.isNotEmpty() -> {
                pulses.strong()
                popup.show(R.drawable.ic_navigation, fresh.joinToString { "${it.lastName} ${it.number}" } + if (fresh.size == 1) " is responding" else " are responding", "Tap to see who is coming.", 7_000)
            }
            was is Own.Sending -> {
                pulses.sent()
                if (own.otherPhones == 0) popup.show(R.drawable.ic_info, "Sent, but no other phone is connected", "Use your radio.", 15_000)
            }
        }
    }

    private fun quiet() {
        handler.removeCallbacksAndMessages(null)
        pulses.stop()
        popup.hide()
    }

    private companion object {
        const val WARN_AFTER_MS = 1_500L
    }
}
