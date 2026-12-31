package com.civicmaps.duress.trial

/** One delayed action at a time: starting again replaces the pending one, so none is left behind. */
class Countdown(
    private val post: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit,
    action: () -> Unit,
) {
    private val task = Runnable { action() }

    fun start(delayMs: Long) {
        cancel()
        post(task, delayMs)
    }

    fun cancel() = remove(task)
}
