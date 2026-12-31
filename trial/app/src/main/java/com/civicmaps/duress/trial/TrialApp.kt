package com.civicmaps.duress.trial

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationStartInfo
import java.time.Instant
import java.time.ZoneId

/** Logs why Android started the app and why it last ended, to explain a service that went away. */
class TrialApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(ActivityManager::class.java)
        trialLog("app opened: version ${versionName(this)}, installed ${clock(installedAt(this))}, ${started(manager)}")
        manager.getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()?.let {
            trialLog("app last ended ${clock(it.timestamp)}: reason ${it.reason}, ${it.description ?: "no detail"}")
        }
    }

    private fun started(manager: ActivityManager): String {
        val start = manager.getHistoricalProcessStartReasons(1).firstOrNull() ?: return "cause unknown"
        val cause = when (start.reason) {
            ApplicationStartInfo.START_REASON_ALARM -> "alarm"
            ApplicationStartInfo.START_REASON_BROADCAST -> "broadcast"
            ApplicationStartInfo.START_REASON_LAUNCHER -> "app icon"
            ApplicationStartInfo.START_REASON_LAUNCHER_RECENTS -> "recent apps"
            ApplicationStartInfo.START_REASON_SERVICE -> "service"
            ApplicationStartInfo.START_REASON_START_ACTIVITY -> "screen"
            else -> "code ${start.reason}"
        }
        return "started by $cause, force-stopped before ${start.wasForceStopped()}"
    }

    private fun clock(ms: Long) =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime().withNano(0).toString()
}
