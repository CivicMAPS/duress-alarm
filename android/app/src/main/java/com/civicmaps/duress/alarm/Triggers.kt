package com.civicmaps.duress.alarm

import kotlin.math.hypot

/** Three separate presses within [windowMs]. */
class TriplePressDetector(private val windowMs: Long = 1500) {
    private val presses = ArrayDeque<Long>()

    fun onDown(timeMs: Long): Boolean {
        presses.addLast(timeMs)
        while (timeMs - presses.first() > windowMs) presses.removeFirst()
        if (presses.size < 3) return false
        presses.clear()
        return true
    }

    fun reset() = presses.clear()
}

/** Fires once after [holdMs]. A thumb rolls as it presses, so only moving further than [reachPx] makes it a drag. */
class HoldDetector(private val reachPx: Float, private val holdMs: Long = HOLD_MS) {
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
        if (hypot(x - startX, y - startY) <= reachPx) return
        dragging = true
        downAt = null
    }

    fun onUp() {
        downAt = null
    }

    fun poll(timeMs: Long): Boolean {
        if (timeMs - (downAt ?: return false) < holdMs) return false
        downAt = null
        return true
    }

    companion object {
        const val HOLD_MS = 1000L
    }
}

/** Where the button is, as parts of the room it has to move in, so that it survives turning the phone. */
data class Place(val x: Float, val y: Float)

fun nearestEdge(x: Int, y: Int, roomX: Int, roomY: Int): Place {
    val left = x.coerceIn(0, roomX)
    val top = y.coerceIn(0, roomY)
    val across = left / roomX.coerceAtLeast(1).toFloat()
    val down = top / roomY.coerceAtLeast(1).toFloat()
    return when (minOf(left, roomX - left, top, roomY - top)) {
        left -> Place(0f, down)
        roomX - left -> Place(1f, down)
        top -> Place(across, 0f)
        else -> Place(across, 1f)
    }
}
