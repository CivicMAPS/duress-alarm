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

    @Test fun `cancel says whether something was waiting`() {
        val countdown = Countdown({ _, _ -> }, {}, {})
        assertEquals(false, countdown.cancel())
        countdown.start(15_000)
        assertEquals(true, countdown.cancel())
        assertEquals(false, countdown.cancel())
    }

    @Test fun `nothing is waiting once it has run`() {
        var posted: Runnable? = null
        val countdown = Countdown({ task, _ -> posted = task }, {}, {})
        countdown.start(15_000)
        posted!!.run()
        assertEquals(false, countdown.cancel())
    }
}
