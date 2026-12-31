package com.civicmaps.duress.trial

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Runs in the new version straight after an update, and tries to bring the SOS button back. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        context.trialLog("updated to version ${versionName(context)}")
        TrialService.restore(context, "update message")
    }
}
