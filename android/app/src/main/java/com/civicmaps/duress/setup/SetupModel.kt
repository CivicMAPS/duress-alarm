package com.civicmaps.duress.setup

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Where setup is up to. The settings themselves are the only record, so it resumes where it stopped. */
class SetupModel(checks: Map<SetupItem, Boolean>) {
    var checks by mutableStateOf(checks)
        private set

    /** The item on screen, or null for the list. */
    var step by mutableStateOf<SetupItem?>(null)
        private set
    var finished by mutableStateOf(false)
        private set
    private val skipped = mutableSetOf<SetupItem>()

    fun begin() {
        skipped.clear()
        next()
    }

    /** Back from a settings page. */
    fun returned(now: Map<SetupItem, Boolean>) {
        checks = now
        if (step?.let { now[it] } == true) next()
    }

    fun later() {
        step?.let(skipped::add)
        next()
    }

    fun back() {
        step = null
    }

    private fun next() {
        step = SetupItem.entries.find { checks[it] != true && it !in skipped }
        finished = step == null
    }
}
