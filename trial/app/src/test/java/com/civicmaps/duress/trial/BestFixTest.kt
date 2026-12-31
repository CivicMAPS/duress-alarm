package com.civicmaps.duress.trial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BestFixTest {
    private val best = BestFix()

    @Test fun `the first fix from each source counts`() {
        assertTrue(best.improves("fused", 300f))
        assertTrue(best.improves("gps", 400f))
    }

    @Test fun `later fixes count only if at least a fifth better than the same source`() {
        best.improves("fused", 300f)
        best.improves("gps", 20f)
        assertFalse(best.improves("fused", 290f))
        assertTrue(best.improves("fused", 240f))
        assertFalse(best.improves("fused", 240f))
    }

    @Test fun `sums up the best of each source`() {
        assertEquals("no fresh fix", best.toString())
        best.improves("fused", 300f)
        best.improves("gps", 12.4f)
        assertEquals("fused 300 m, gps 12 m", best.toString())
    }
}
