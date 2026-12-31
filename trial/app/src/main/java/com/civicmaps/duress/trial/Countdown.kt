package com.civicmaps.duress.trial

/** One delayed action at a time: starting again replaces the pending one, so none is left behind. */
class Countdown(
    private val post: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit,
    action: () -> Unit,
) {
    private var waiting = false
    private val task = Runnable {
        waiting = false
        action()
    }

    fun start(delayMs: Long) {
        cancel()
        waiting = true
        post(task, delayMs)
    }

    /** True if something was waiting. */
    fun cancel(): Boolean {
        remove(task)
        return waiting.also { waiting = false }
    }
}
