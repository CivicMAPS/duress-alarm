package com.civicmaps.duress.live

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock

private const val EVERY = 15 * 60_000L
private const val SHIFT = 12 * 3_600_000L

fun newProblems(now: Set<String>, told: Set<String>): Set<String> = now - told

fun remindersDue(since: Long, now: Long): Int = ((now - since) / SHIFT).toInt().coerceAtLeast(0)

fun nextCheck(since: Long, now: Long): Long = minOf(now + EVERY, since + (remindersDue(since, now) + 1) * SHIFT).coerceAtLeast(now + 1_000)

/**
 * Wakes the app every 15 minutes while an officer is signed on. In the phone trials, exact alarms
 * were the only thing that survived an update force-stopping the app.
 */
object Recheck {
    const val CHECK = "com.civicmaps.duress.CHECK"

    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is declared, and checked below.
    fun schedule(context: Context, since: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        // Time since the phone started, so that correcting its clock does not move the check.
        val now = System.currentTimeMillis()
        val at = SystemClock.elapsedRealtime() + nextCheck(since, now) - now
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(context))
        else alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(context))
    }

    fun cancel(context: Context) = context.getSystemService(AlarmManager::class.java).cancel(pending(context))

    private fun pending(context: Context) = PendingIntent.getBroadcast(
        context, 1, Intent(context, StartReceiver::class.java).setAction(CHECK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
