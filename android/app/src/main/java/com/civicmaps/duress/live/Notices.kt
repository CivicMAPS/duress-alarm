package com.civicmaps.duress.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.civicmaps.duress.MainActivity
import com.civicmaps.duress.R
import com.civicmaps.duress.alarm.Own
import com.civicmaps.duress.session.Ended
import com.civicmaps.duress.ui.Problem
import com.civicmaps.duress.ui.endedText

object Notices {
    const val RUNNING = 1
    const val PROBLEM = 2
    const val REMINDER = 3
    private const val ENDED = 4
    const val UNSURE = 5
    const val NOT_SENT = 6
    private const val QUIET = "running"
    const val ATTENTION = "attention"

    fun channels(context: Context) = manager(context).createNotificationChannels(
        listOf(
            NotificationChannel(QUIET, "Signed on", NotificationManager.IMPORTANCE_LOW),
            // The normal notification tone, never the siren.
            NotificationChannel(ATTENTION, "Needs your attention", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) },
        ),
    )

    /** During the officer's own alarm a locked phone still shows only "Signed on". */
    fun running(context: Context, own: Own? = null): Notification {
        val plain = build(context, QUIET, "Signed on", "Tap to see whether this phone is ready.").setOngoing(true).build()
        val (title, text) = when (own) {
            null -> return plain
            is Own.Sending -> "Your alarm is not sent yet" to "Still trying. Use your radio if you can."
            is Own.Cancelling -> "Your alarm is not cancelled yet" to "Still trying."
            is Own.Active -> "Your alarm is active" to own.alarm.responders.size.let { if (it == 0) "Sent. Tap to see who is coming." else "$it responding. Tap to see who is coming." }
        }
        return build(context, QUIET, title, text).setOngoing(true).setPublicVersion(plain).build()
    }

    fun own(context: Context, own: Own?) = manager(context).notify(RUNNING, running(context, own))

    fun notSent(context: Context) {
        channels(context)
        show(context, NOT_SENT, build(context, ATTENTION, "Your alarm was not sent", "You were signed off before it reached the server. Use your radio."))
    }

    fun notReady(context: Context, problems: List<Problem>) =
        show(context, PROBLEM, build(context, ATTENTION, "This phone is not ready", problems.joinToString(". ") { it.title } + "."))

    fun stillSignedOn(context: Context, hours: Int) = show(
        context, REMINDER,
        build(context, ATTENTION, "Still signed on after $hours hours", "Sign off if your shift has ended.")
            .addAction(action(context, "Sign off", open(context, MainActivity.SIGN_OFF)))
            .addAction(action(context, "Stay on", PendingIntent.getBroadcast(context, 3, Intent(context, StayOnReceiver::class.java), PendingIntent.FLAG_IMMUTABLE))),
    )

    fun ended(context: Context, ended: Ended) {
        val (title, body) = endedText(ended.reason, ended.at)
        show(context, ENDED, build(context, ATTENTION, "Alarms are off. $title", body))
    }

    fun unreadable(context: Context) {
        channels(context)
        show(context, UNSURE, build(context, ATTENTION, "Open Duress to check you are signed on", "This phone could not read who is signed on, so alarms may be off."))
    }

    fun cancel(context: Context, id: Int) = manager(context).cancel(id)

    private fun build(context: Context, channel: String, title: String, text: String) = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_shield).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
        .setContentIntent(open(context, null)).setAutoCancel(true)
        // On a locked phone, say nothing about why.
        .setVisibility(Notification.VISIBILITY_PRIVATE)

    private fun show(context: Context, id: Int, notification: Notification.Builder) = manager(context).notify(id, notification.build())

    private fun action(context: Context, name: String, intent: PendingIntent) =
        Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_check), name, intent).build()

    private fun open(context: Context, action: String?) = PendingIntent.getActivity(
        context, if (action == null) 1 else 2, Intent(context, MainActivity::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
