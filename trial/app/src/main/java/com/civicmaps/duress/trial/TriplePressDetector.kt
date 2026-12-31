package com.civicmaps.duress.trial

/** Fires on the third separate press inside [windowMs]. Key repeats from holding are ignored. */
class TriplePressDetector(private val windowMs: Long = 1500) {
    private val presses = ArrayDeque<Long>()

    fun onDown(timeMs: Long, repeatCount: Int): Boolean {
        if (repeatCount > 0) return false
        presses.addLast(timeMs)
        while (timeMs - presses.first() > windowMs) presses.removeFirst()
        if (presses.size < 3) return false
        presses.clear()
        return true
    }

    fun reset() = presses.clear()
}
