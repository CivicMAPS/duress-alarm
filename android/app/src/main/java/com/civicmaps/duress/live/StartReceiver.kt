package com.civicmaps.duress.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** After a restart, an update, or the 15-minute alarm: make sure the service is running. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in listOf(Recheck.CHECK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) LiveService.check(context)
    }
}

/** "Stay on" only puts the reminder away. It comes back in 12 hours. */
class StayOnReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Notices.cancel(context, Notices.REMINDER)
}
