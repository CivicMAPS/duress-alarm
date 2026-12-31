package com.civicmaps.duress.trial

import kotlin.math.hypot

/** Fires once after a still press of [holdMs]. Moving further than [slopPx] makes it a drag. */
class HoldDetector(private val holdMs: Long = 1000, private val slopPx: Float) {
    private var downAt: Long? = null
    private var startX = 0f
    private var startY = 0f

    var dragging = false
        private set

    fun onDown(x: Float, y: Float, timeMs: Long) {
        startX = x
        startY = y
        downAt = timeMs
        dragging = false
    }

    fun onMove(x: Float, y: Float) {
        if (hypot(x - startX, y - startY) > slopPx) {
            dragging = true
            downAt = null
        }
    }

    fun onUp() {
        downAt = null
    }

    fun poll(timeMs: Long): Boolean {
        val start = downAt ?: return false
        if (timeMs - start < holdMs) return false
        downAt = null
        return true
    }

    companion object {
        /** A thumb rolls as it presses, so only leaving the button's own radius counts as a drag. */
        fun forButton(sizePx: Int) = HoldDetector(slopPx = sizePx / 2f)
    }
}
