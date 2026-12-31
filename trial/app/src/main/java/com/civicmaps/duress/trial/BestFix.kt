package com.civicmaps.duress.trial

/** Picks out the first location fix from each source, then only those at least a fifth more accurate. */
class BestFix {
    private val best = sortedMapOf<String, Float>()

    fun improves(source: String, accuracy: Float): Boolean {
        val previous = best[source]
        if (previous != null && accuracy > previous * 0.8f) return false
        best[source] = accuracy
        return true
    }

    override fun toString() =
        if (best.isEmpty()) "no fresh fix" else best.entries.joinToString { "${it.key} ${it.value.toInt()} m" }
}
