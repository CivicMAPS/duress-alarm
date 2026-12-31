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
import com.civicmaps.duress.session.Ended
import com.civicmaps.duress.ui.Problem
import com.civicmaps.duress.ui.endedText

object Notices {
    const val RUNNING = 1
    const val PROBLEM = 2
    const val REMINDER = 3
    private const val ENDED = 4
    const val UNSURE = 5
    private const val QUIET = "running"
    const val ATTENTION = "attention"

    fun channels(context: Context) = manager(context).createNotificationChannels(
        listOf(
            NotificationChannel(QUIET, "Signed on", NotificationManager.IMPORTANCE_LOW),
            // The normal notification tone, never the siren.
            NotificationChannel(ATTENTION, "Needs your attention", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) },
        ),
    )

    fun running(context: Context): Notification =
        build(context, QUIET, "Signed on", "Tap to see whether this phone is ready.").setOngoing(true).build()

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
