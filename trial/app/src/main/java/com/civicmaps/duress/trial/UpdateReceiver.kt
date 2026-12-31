package com.civicmaps.duress.trial

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Tries to bring the SOS button back after an update, or once the phone is unlocked after a restart. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                context.trialLog("updated to version ${versionName(context)}")
                TrialService.restore(context, "update message")
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                context.trialLog("phone restarted")
                TrialService.restore(context, "phone restart")
            }
        }
    }
}
