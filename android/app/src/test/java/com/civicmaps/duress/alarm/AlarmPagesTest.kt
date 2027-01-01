package com.civicmaps.duress.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlarmPagesTest {
    private var state = DeskState()
    private var pages = AlarmPages()
    private fun see(next: DeskState = state): AlarmPage? {
        state = next
        pages = pages.after(state)
        return pages.page(state)
    }
    private fun others(vararg alarms: Alarm) = DeskState(others = alarms.toList())
    private val own = Own.Active(alarm("m", "SMITH", "p"))

    @Test
    fun `no alarm, no page`() = assertNull(see(others(alarm("b", ended = Outcome.FalseAlarm))))

    @Test
    fun `one alarm opens on it, going back leaves it, and opening the app shows it again`() {
        assertEquals(AlarmPage.One(alarm("b"), false), see(others(alarm("b"))))
        pages = pages.back(state)
        assertNull(see())
        assertNull("the same alarm, answered by someone", see(others(alarm("b", responders = listOf(Responder("TAYLOR", "5190", "x"))))))
        pages = pages.reopened()
        assertEquals("b", (see() as AlarmPage.One).alarm.id)
    }

    @Test
    fun `a new alarm comes up even when an older one was left`() {
        see(others(alarm("b")))
        pages = pages.back(state)
        assertEquals("c", (see(others(alarm("c"), alarm("b", responding = true))) as AlarmPage.One).alarm.id)
    }

    @Test
    fun `several are a list, newest first, and back from one returns to it`() {
        val two = others(alarm("c"), alarm("b"))
        assertEquals(AlarmPage.Several(listOf(alarm("c"), alarm("b")), emptySet()), see(two))
        pages = pages.opened("b")
        assertEquals("b", (see() as AlarmPage.One).alarm.id)
        pages = pages.back(state)
        assertEquals(2, (see() as AlarmPage.Several).alarms.size)
        pages = pages.back(state)
        assertNull(see())
    }

    @Test
    fun `a second alarm does not push away the one being read`() {
        see(others(alarm("b", responding = true)))
        assertEquals("b", (see(others(alarm("c"), alarm("b", responding = true))) as AlarmPage.One).alarm.id)
    }

    @Test
    fun `the alarm being read says when it has ended, then the next one comes up`() {
        see(others(alarm("b")))
        val over = alarm("b", ended = Outcome.ThreatResolved)
        assertEquals(AlarmPage.Ended(over), see(others(alarm("c"), over)))
        pages = pages.back(state)
        assertEquals("c", (see() as AlarmPage.One).alarm.id)
    }

    @Test
    fun `your own alarm comes before everything, and cancelling asks for a reason first`() {
        see(others(alarm("b")))
        assertEquals(AlarmPage.Mine(own, listOf(alarm("b"))), see(DeskState(own, listOf(alarm("b"), alarm("c", ended = Outcome.FalseAlarm)))))
        pages = pages.cancelling()
        assertEquals(AlarmPage.Cancel, see())
        pages = pages.back(state)
        assertEquals(AlarmPage.Mine(own, listOf(alarm("b"))), see())
        pages = pages.cancelling()
        val sent = Own.Cancelling("p", Outcome.FalseAlarm)
        assertEquals(AlarmPage.Mine(sent), see(DeskState(sent)))
        val ended = alarm("m", "SMITH", "p", Outcome.FalseAlarm)
        assertEquals(AlarmPage.Ended(ended), see(DeskState(ended = ended)))
        assertEquals("a later alarm does not start at cancel", AlarmPage.Mine(own), see(DeskState(own)))
    }
}
