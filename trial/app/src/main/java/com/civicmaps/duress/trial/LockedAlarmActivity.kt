package com.civicmaps.duress.trial

import android.app.Activity
import android.os.Bundle

/** [phone] is from [phoneState]. When the phone is in use the banner is enough. */
fun alarmScreenMissing(phone: String, shown: Boolean) = phone != "on" && !shown

/** Shown over the lock screen while the trial alarm sounds. */
class LockedAlarmActivity : Activity() {
    private lateinit var panel: AlarmPanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        panel = AlarmPanel(this) { TrialService.stopAlarm("lock screen button") }
        setContentView(panel.view)
        trialLog("lock screen alarm shown")
    }

    override fun onStart() {
        super.onStart()
        if (!TrialService.alarming) return finish()
        open = this
        panel.startFlashing()
    }

    override fun onStop() {
        panel.stopFlashing()
        if (open === this) open = null
        super.onStop()
    }

    companion object {
        private var open: LockedAlarmActivity? = null

        val showing get() = open != null

        fun close() {
            open?.finish()
        }
    }
}
