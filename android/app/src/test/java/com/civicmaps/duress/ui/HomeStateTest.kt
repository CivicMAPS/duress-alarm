package com.civicmaps.duress.ui

import com.civicmaps.duress.live.Connection
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.Ended
import com.civicmaps.duress.setup.SetupItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HomeStateTest {
    private val on = SetupItem.entries.associateWith { true }
    private fun state(
        ended: Ended? = null, setup: Map<SetupItem, Boolean> = on, connection: Connection = Connection.Live(0), now: Long = 0, lowest: String? = "0.1.0",
    ) = homeState(ended, setup, connection, now, lowest, "0.1.0")

    @Test
    fun `everything on and connected is setup complete`() = assertEquals(HomeState.SetupComplete, state())

    @Test
    fun `an ended session is signed off whatever else is true`() {
        assertEquals(HomeState.SignedOff(EndReason.Replaced, 5), state(ended = Ended(EndReason.Replaced, 5, "SMITH", "4821", "EXAMPLE")))
    }

    @Test
    fun `each setting that is off is a problem, in setup order`() {
        val off = on + (SetupItem.Battery to false) + (SetupItem.Overlay to false)
        assertEquals(HomeState.NotReady(listOf(Problem.Off(SetupItem.Overlay), Problem.Off(SetupItem.Battery))), state(setup = off))
        assertEquals("nothing known", 8, (state(setup = emptyMap()) as HomeState.NotReady).problems.size)
    }

    @Test
    fun `a short reconnect is not a problem, a minute without a connection is`() {
        assertEquals(HomeState.SetupComplete, state(connection = Connection.Reconnecting(1000), now = 60_999))
        assertEquals(HomeState.NotReady(listOf(Problem.NoConnection)), state(connection = Connection.Reconnecting(1000), now = 61_000))
    }

    @Test
    fun `a version below the lowest allowed is a problem, compared as numbers`() {
        assertEquals(HomeState.NotReady(listOf(Problem.OldApp)), state(lowest = "0.1.1"))
        assertEquals(HomeState.SetupComplete, state(lowest = "0.0.10"))
        assertEquals(HomeState.NotReady(listOf(Problem.OldApp)), homeState(null, on, Connection.Live(0), 0, "0.10.0", "0.9.0"))
        assertEquals(HomeState.SetupComplete, state(lowest = null))
    }

    @Test
    fun `no wording says alarms work`() {
        val words = listOf(HomeState.SetupComplete.title, HomeState.SetupComplete.detail).joinToString(" ")
        assertFalse(Regex("ready|can send|will", RegexOption.IGNORE_CASE).containsMatchIn(words))
    }
}
