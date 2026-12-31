package com.civicmaps.duress.trial

import org.junit.Assert.assertEquals
import org.junit.Test

class CountdownTest {
    private val queue = mutableListOf<Runnable>()
    private var fired = 0
    private val countdown = Countdown({ task, _ -> queue.add(task) }, { task -> queue.removeAll { it === task } }) { fired++ }

    private fun runQueue() = queue.toList().also { queue.clear() }.forEach { it.run() }

    @Test fun secondPressReplacesTheFirst() {
        countdown.start(15_000); countdown.start(15_000)
        runQueue()
        assertEquals(1, fired)
    }

    @Test fun cancelStopsAPendingCountdown() {
        countdown.start(15_000); countdown.cancel()
        runQueue()
        assertEquals(0, fired)
    }
}
