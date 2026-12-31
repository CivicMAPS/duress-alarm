package com.civicmaps.duress.trial

/**
 * Lets one update run at a time. Android allows one silent update every 30 seconds, so a second
 * request makes it ask for a tap. Main thread only.
 */
class UpdateGate {
    private var busy = false

    fun tryStart(): Boolean {
        if (busy) return false
        busy = true
        return true
    }

    fun finish() {
        busy = false
    }
}
