package com.civicmaps.duress.trial

import android.accessibilityservice.AccessibilityService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/** Sees volume keys while any app is open. Never consumes them, so the volume still changes. */
class VolumeKeyService : AccessibilityService() {
    private val detector = TriplePressDetector()

    override fun onServiceConnected() = trialLog("volume button access connected")

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (event.repeatCount == 0) trialLog("volume down seen (accessibility)")
                if (detector.onDown(event.eventTime, event.repeatCount)) {
                    TrialService.trigger(this, "volume-accessibility")
                }
            }
            KeyEvent.KEYCODE_VOLUME_UP -> detector.reset()
        }
        return false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit
}
