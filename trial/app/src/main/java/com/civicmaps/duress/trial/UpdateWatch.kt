package com.civicmaps.duress.trial

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

private const val CHECK_EVERY_MS = 10_000L
private const val CHECKS = 30
private const val REQUESTED_AT = "requested_at"
private const val CHECKS_LEFT = "checks_left"

/**
 * Checks the service is running for five minutes after an update is requested. In two trials a
 * silent update force-stopped the app and Android's "you were updated" message never came. Exact
 * alarms survived that and may start the service. They do not survive a force stop by the user.
 */
object UpdateWatch {
    data class Step(val restart: Boolean, val checksLeft: Int)

    fun next(wanted: Boolean, running: Boolean, updated: Boolean, checksLeft: Int) =
        Step(restart = wanted && !running, checksLeft = if (!wanted || running && updated) 0 else checksLeft - 1)

    fun begin(context: Context) = schedule(context, System.currentTimeMillis(), CHECKS)

    fun cancel(context: Context) =
        context.getSystemService(AlarmManager::class.java).cancel(pending(context, Intent()))

    fun schedule(context: Context, requestedAt: Long, checksLeft: Int) {
        val extras = Intent().putExtra(REQUESTED_AT, requestedAt).putExtra(CHECKS_LEFT, checksLeft)
        context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + CHECK_EVERY_MS, pending(context, extras),
        )
    }

    private fun pending(context: Context, extras: Intent) = PendingIntent.getBroadcast(
        context, 2, Intent(context, UpdateWatchReceiver::class.java).putExtras(extras),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    class UpdateWatchReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val requestedAt = intent.getLongExtra(REQUESTED_AT, 0)
            val updated = installedAt(context) > requestedAt
            val running = TrialService.running
            val step = next(TrialService.wanted(context), running, updated, intent.getIntExtra(CHECKS_LEFT, 0))
            if (step.checksLeft > 0) schedule(context, requestedAt, step.checksLeft)
            if (updated || !running) context.trialLog("update check: installed $updated, service running $running")
            if (step.restart) TrialService.restore(context, "update check")
        }
    }
}

fun installedAt(context: Context): Long =
    context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
