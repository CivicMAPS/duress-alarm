package com.civicmaps.duress.trial

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import java.io.IOException

private const val UPDATE_ASSET = "update.apk"
private val gate = UpdateGate()

/** Installs the newer version carried inside this one, asking Android to do it without a tap. */
class Updater(private val context: Context) {
    val available get() = context.assets.list("").orEmpty().contains(UPDATE_ASSET)

    fun installBundledUpdate() {
        if (!gate.tryStart()) return context.trialLog("update already requested")
        context.trialLog("update requested")
        try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            installer.openSession(installer.createSession(params)).use { session ->
                session.openWrite(UPDATE_ASSET, 0, -1).use { out ->
                    context.assets.open(UPDATE_ASSET).use { it.copyTo(out) }
                    session.fsync(out)
                }
                val result = PendingIntent.getBroadcast(
                    context, 0, Intent(context, InstallResultReceiver::class.java),
                    // Android fills in the result, so this one must be mutable.
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                if (TrialService.running) UpdateWatch.begin(context)
                session.commit(result.intentSender)
            }
        } catch (e: IOException) {
            gate.finish()
            UpdateWatch.cancel(context)
            context.trialLog("update failed: ${e.message}")
        } catch (e: SecurityException) {
            gate.finish()
            UpdateWatch.cancel(context)
            context.trialLog("update refused: ${e.message}")
        }
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                context.trialLog("update asked for a tap")
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> context.trialLog("update installed")
            else -> {
                gate.finish()
                UpdateWatch.cancel(context)
                context.trialLog(
                    "update failed ($status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}",
                )
            }
        }
    }
}
