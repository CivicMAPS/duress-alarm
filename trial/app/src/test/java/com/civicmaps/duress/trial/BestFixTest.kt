package com.civicmaps.duress.trial

import org.junit.Assert.assertEquals
import org.junit.Test

class BestFixTest {
    @Test fun `reports the first fix and then only clearly better ones`() {
        val best = BestFix()
        assertEquals(listOf(true, false, false, true, false, true), listOf(300f, 300f, 290f, 40f, 60f, 5f).map(best::improves))
    }
}
