package com.civicmaps.duress.trial

/** Picks out the first location fix, then only those at least a fifth more accurate than the best so far. */
class BestFix {
    var best: Float? = null
        private set

    fun improves(accuracy: Float): Boolean {
        val previous = best
        if (previous != null && accuracy > previous * 0.8f) return false
        best = accuracy
        return true
    }
}
