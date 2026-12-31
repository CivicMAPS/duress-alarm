package com.civicmaps.duress.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecheckTest {
    private val hour = 3_600_000L

    @Test
    fun `each problem is told once, and again only after it was fixed`() {
        assertEquals(setOf("a"), newProblems(now = setOf("a"), told = emptySet()))
        assertEquals(emptySet<String>(), newProblems(now = setOf("a"), told = setOf("a")))
        assertEquals(setOf("b"), newProblems(now = setOf("a", "b"), told = setOf("a")))
    }

    @Test
    fun `the reminder comes every 12 hours`() {
        assertEquals(0, remindersDue(since = 0, now = 12 * hour - 1))
        assertEquals(1, remindersDue(since = 0, now = 12 * hour))
        assertEquals(1, remindersDue(since = 0, now = 24 * hour - 1))
        assertEquals(2, remindersDue(since = 0, now = 24 * hour))
        assertEquals("a clock set back", 0, remindersDue(since = 5 * hour, now = 0))
    }

    @Test
    fun `the next check is in 15 minutes, or sooner for a reminder`() {
        assertEquals(hour / 4, nextCheck(since = 0, now = 0))
        assertEquals(12 * hour, nextCheck(since = 0, now = 12 * hour - 60_000))
        assertTrue(nextCheck(since = 0, now = 12 * hour) > 12 * hour)
        assertFalse(nextCheck(since = 0, now = 24 * hour - 1) <= 24 * hour - 1)
    }
}
