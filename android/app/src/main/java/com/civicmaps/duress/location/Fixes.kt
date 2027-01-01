package com.civicmaps.duress.location

import com.civicmaps.duress.alarm.DeskState
import com.civicmaps.duress.alarm.Own

/** Where this phone is, within [accuracy] metres. [at] counts from when the phone started, as its clock can be wrong. */
data class Fix(val lat: Double, val lon: Double, val accuracy: Float, val at: Long) {
    /** A position must never reach a log or a crash report. */
    override fun toString() = "Fix"
}

private const val RECENT_MS = 10_000L

/** The newest, unless it is at least twice as inaccurate as one less than 10 seconds older. */
fun better(old: Fix?, new: Fix): Fix {
    if (old == null) return new
    val (earlier, later) = if (new.at < old.at) new to old else old to new
    return if (later.accuracy >= 2 * earlier.accuracy && later.at - earlier.at < RECENT_MS) earlier else later
}

/** A responder shares once the server has confirmed it. */
fun sharing(state: DeskState): Boolean =
    state.own is Own.Sending || state.own is Own.Active || state.others.any { it.active && it.responding }
