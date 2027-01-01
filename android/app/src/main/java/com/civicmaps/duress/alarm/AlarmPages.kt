package com.civicmaps.duress.alarm

sealed interface AlarmPage {
    /** [others] are the active alarms of colleagues. */
    data class Mine(val own: Own, val others: List<Alarm> = emptyList()) : AlarmPage
    data object Cancel : AlarmPage
    data class One(val alarm: Alarm, val telling: Boolean) : AlarmPage
    data class Several(val alarms: List<Alarm>, val telling: Set<String>) : AlarmPage
    data class Ended(val alarm: Alarm) : AlarmPage
}

/** Which alarm page the app is on. [looking] is the alarm being read, and [left] holds those the officer went back from. */
data class AlarmPages(private val looking: String? = null, private val left: Set<String> = emptySet(), private val cancel: Boolean = false) {
    /** Call for each new state before [page]. */
    fun after(state: DeskState): AlarmPages {
        if (state.own != null) return copy(looking = null, cancel = cancel && state.own !is Own.Cancelling)
        val still = looking?.takeIf { id -> state.others.any { it.id == id } }
        return copy(looking = still ?: waiting(state).singleOrNull()?.id, cancel = false)
    }

    fun page(state: DeskState): AlarmPage? {
        if (state.own != null) return if (cancel) AlarmPage.Cancel else AlarmPage.Mine(state.own, state.others.filter { it.active })
        if (state.ended != null) return AlarmPage.Ended(state.ended)
        val one = state.others.find { it.id == looking }
        if (one != null) return if (one.active) AlarmPage.One(one, one.id in state.telling) else AlarmPage.Ended(one)
        return if (waiting(state).isEmpty()) null else AlarmPage.Several(state.others.filter { it.active }, state.telling)
    }

    private fun waiting(state: DeskState) = state.others.filter { it.active && it.id !in left }

    fun opened(id: String) = copy(looking = id)
    fun cancelling() = copy(cancel = true)

    /** The officer opened the app, so show what is going on. */
    fun reopened() = copy(left = emptySet())

    fun back(state: DeskState): AlarmPages = when {
        cancel -> copy(cancel = false)
        // From one of several to the list. From the only one, or the list, to the home screen.
        looking != null && waiting(state).any { it.id != looking } -> copy(looking = null)
        else -> copy(looking = null, left = state.others.map { it.id }.toSet())
    }
}
