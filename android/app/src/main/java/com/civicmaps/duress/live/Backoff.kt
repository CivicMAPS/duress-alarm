package com.civicmaps.duress.live

import kotlin.random.Random

/** Waits between tries. A little chance is added so that every phone does not return at the same moment. */
class Backoff(
    private val waits: List<Long> = listOf(1_000, 2_000, 4_000, 8_000, 16_000, 30_000),
    private val random: Random = Random.Default,
) {
    private var tries = 0

    fun next(): Long = waits[tries.coerceAtMost(waits.lastIndex)].also { tries++ }.let { it + (it * random.nextDouble() / 5).toLong() }

    fun reset() {
        tries = 0
    }
}
