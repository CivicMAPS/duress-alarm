package com.civicmaps.duress.location

import com.civicmaps.duress.alarm.DeskState
import com.civicmaps.duress.alarm.Outcome
import com.civicmaps.duress.alarm.Own
import com.civicmaps.duress.alarm.alarm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FixesTest {
    private fun fix(accuracy: Int, seconds: Int) = Fix(0.001, 0.001, accuracy.toFloat(), seconds * 1000L)

    @Test
    fun `the newest fix is kept, unless it is far worse than a recent one`() {
        val good = fix(8, 100)
        assertEquals("the first", good, better(null, good))
        for ((new, kept) in listOf(
            fix(8, 101) to true, fix(15, 101) to true, // Standing still or a little worse: newer is better.
            fix(16, 109) to false, fix(300, 101) to false,
            fix(16, 111) to true, fix(300, 111) to true, // Better a rough position than an old one.
        )) assertEquals("$new", if (kept) new else good, better(good, new))
    }

    @Test
    fun `a rough first fix is replaced, whichever order they arrive in`() {
        val rough = fix(300, 100)
        assertEquals(fix(8, 101), better(rough, fix(8, 101)))
        assertEquals("a little older but far better", fix(8, 99), better(rough, fix(8, 99)))
        assertEquals("older and no better", fix(8, 100), better(fix(8, 100), fix(8, 99)))
        assertEquals("good but long ago", rough, better(rough, fix(8, 80)))
    }

    @Test
    fun `a position is shared only with a part in an active alarm`() {
        val mine = alarm("a", "SMITH", "p")
        fun others(vararg a: com.civicmaps.duress.alarm.Alarm) = DeskState(others = a.toList())
        for ((state, shared) in listOf(
            DeskState() to false,
            DeskState(own = Own.Sending("p")) to true,
            DeskState(own = Own.Active(mine)) to true,
            DeskState(own = Own.Cancelling("p", Outcome.FalseAlarm)) to false,
            DeskState(ended = mine) to false,
            others(alarm("b")) to false,
            others(alarm("b")).copy(telling = setOf("b")) to false, // The server has not confirmed it yet.
            others(alarm("b", responding = true)) to true,
            others(alarm("b", responding = true, ended = Outcome.ThreatResolved)) to false,
            others(alarm("b", responding = true, ended = Outcome.ThreatResolved), alarm("c", responding = true)) to true,
            others(alarm("b", responding = true)).copy(own = Own.Cancelling("p", Outcome.FalseAlarm)) to true,
        )) if (shared) assertTrue("$state", sharing(state)) else assertFalse("$state", sharing(state))
    }

    @Test
    fun `a fix never prints where it is`() = assertFalse("0.001" in "${fix(8, 1)}")
}
