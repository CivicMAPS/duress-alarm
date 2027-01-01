@file:OptIn(ExperimentalCoroutinesApi::class)

package com.civicmaps.duress.alarm

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** An alarm of someone else unless [phoneId] is given. */
fun alarm(id: String, name: String = "JONES", phoneId: String? = null, ended: Outcome? = null, responding: Boolean = false, responders: List<Responder> = emptyList()) =
    Alarm(id, name, "3307", "2027-01-01T04:36:08Z", ended?.let { "2027-01-01T04:49:31Z" }, ended, ended?.let { name }, phoneId, responding, responders)

/** Answers like the server, or does whatever [next] says. */
class FakeServer : AlarmApi {
    val asked = mutableListOf<Pair<String, Map<String, String>>>()
    var next: suspend (String, Map<String, String>) -> Answer = { _, _ -> throw IOException("no signal") }
    override suspend fun send(path: String, fields: Map<String, String>): Answer {
        asked += path to fields
        return next(path, fields)
    }
}

private fun AlarmDesk.received(revision: Long, alarms: List<Alarm>) = received(AlarmNews(revision, alarms))

class AlarmDeskTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = FakeServer()
    private val file by lazy { File(folder.root, "alarm") }

    private fun TestScope.desk(job: Job = Job(backgroundScope.coroutineContext[Job])) =
        AlarmDesk(file, server, CoroutineScope(StandardTestDispatcher(testScheduler) + job))

    private fun phoneIds() = server.asked.map { it.second["phoneId"] }

    @Test
    fun `the first try starts at once, and it is active only after the server's answer`() = runTest {
        val answer = CompletableDeferred<Answer>()
        server.next = { _, _ -> answer.await() }
        val desk = desk()
        assertTrue(desk.raise(Trigger.Volume))
        runCurrent()
        assertEquals(0, currentTime)
        assertEquals("alarms" to "volume", server.asked.single().let { it.first to it.second["by"] })
        val id = phoneIds().single()!!
        assertEquals(Own.Sending(id), desk.state.value.own)
        assertFalse("one at a time", desk.raise(Trigger.Button))
        answer.complete(Answer(4, alarm("a", "SMITH", id), 7))
        runCurrent()
        assertEquals(Own.Active(alarm("a", "SMITH", id), 7), desk.state.value.own)
        assertFalse(desk.raise(Trigger.Button))
        assertEquals(1, server.asked.size)
    }

    @Test
    fun `it keeps trying as the same alarm until it is answered`() = runTest {
        server.next = { _, f -> if (server.asked.size <= 10) throw IOException() else Answer(1, alarm("a", phoneId = f["phoneId"]), 1) }
        val desk = desk()
        desk.raise(Trigger.Button)
        advanceTimeBy(19_900)
        assertTrue(desk.state.value.own is Own.Sending)
        advanceTimeBy(200)
        assertTrue(desk.state.value.own is Own.Active)
        assertEquals(11, server.asked.size)
        assertEquals(1, phoneIds().toSet().size)
        assertFalse("nothing left to send", file.exists())
    }

    @Test
    fun `a try with no answer is given up after 5 seconds`() = runTest {
        server.next = { _, _ -> awaitCancellation() }
        desk().raise(Trigger.Button)
        advanceTimeBy(6_900)
        assertEquals(1, server.asked.size)
        advanceTimeBy(200)
        assertEquals(2, server.asked.size)
    }

    @Test
    fun `a new connection means trying again at once`() = runTest {
        val desk = desk()
        desk.raise(Trigger.Button)
        runCurrent()
        desk.connected()
        runCurrent()
        assertEquals(0, currentTime)
        assertEquals(2, server.asked.size)
    }

    @Test
    fun `an unsent alarm survives a restart of the phone`() = runTest {
        val before = Job()
        desk(before).raise(Trigger.Volume)
        runCurrent()
        before.cancel()
        server.next = { _, f -> Answer(1, alarm("a", phoneId = f["phoneId"]), 1) }
        val after = desk()
        assertTrue(after.state.value.own is Own.Sending)
        runCurrent()
        assertTrue(after.state.value.own is Own.Active)
        assertEquals(1, phoneIds().toSet().size)
        assertEquals("volume", server.asked.last().second["by"])
    }

    @Test
    fun `cancelling before it was sent sends only the cancel, also after a restart`() = runTest {
        val before = Job()
        val desk = desk(before)
        desk.raise(Trigger.Button)
        runCurrent()
        val id = phoneIds().single()!!
        desk.cancel(Outcome.FalseAlarm)
        runCurrent()
        assertEquals(Own.Cancelling(id, Outcome.FalseAlarm), desk.state.value.own)
        before.cancel()
        server.asked.clear()
        server.next = { _, f -> Answer(2, alarm("a", phoneId = f["phoneId"], ended = Outcome.FalseAlarm), null) }
        val after = desk()
        assertEquals(Own.Cancelling(id, Outcome.FalseAlarm), after.state.value.own)
        runCurrent()
        assertEquals(listOf("alarms/cancel" to mapOf("phoneId" to id, "outcome" to "false_alarm")), server.asked)
        assertNull(after.state.value.own)
        assertEquals("a", after.state.value.ended?.id)
        assertFalse(file.exists())
    }

    private fun TestScope.active(desk: AlarmDesk, revision: Long = 5): String {
        server.next = { _, f -> Answer(revision, alarm("a", "SMITH", f["phoneId"]), 1) }
        desk.raise(Trigger.Button)
        runCurrent()
        return phoneIds().last()!!
    }

    @Test
    fun `a list from before the alarm does not end it, and a later one updates it`() = runTest {
        val desk = desk()
        val id = active(desk)
        desk.received(4, emptyList())
        assertTrue(desk.state.value.own is Own.Active)
        val answered = alarm("a", "SMITH", id, responders = listOf(Responder("JONES", "3307", "2027-01-01T04:36:20Z")))
        desk.received(6, listOf(answered))
        assertEquals(Own.Active(answered, 1), desk.state.value.own)
    }

    @Test
    fun `a list that arrives while sending does not stop the sending`() = runTest {
        val desk = desk()
        desk.raise(Trigger.Button)
        runCurrent()
        desk.received(9, emptyList())
        assertTrue(desk.state.value.own is Own.Sending)
    }

    @Test
    fun `an administrator closing it ends it`() = runTest {
        val desk = desk()
        val id = active(desk)
        val closed = alarm("a", "SMITH", id, ended = Outcome.ClosedByAdministrator)
        desk.received(6, listOf(closed))
        assertNull(desk.state.value.own)
        assertEquals(closed, desk.state.value.ended)
        desk.seen()
        assertNull(desk.state.value.ended)
        desk.received(6, listOf(closed))
        assertNull("told once", desk.state.value.ended)
    }

    @Test
    fun `an alarm raised on an earlier phone shows here and can be cancelled`() = runTest {
        val desk = desk()
        desk.received(3, listOf(alarm("a", "SMITH", "other-phone")))
        assertEquals(Own.Active(alarm("a", "SMITH", "other-phone"), null), desk.state.value.own)
        desk.cancel(Outcome.ThreatResolved)
        runCurrent()
        assertEquals("other-phone", phoneIds().single())
    }

    @Test
    fun `the siren stops on acknowledge before the server answers, and only a new alarm starts it`() = runTest {
        val desk = desk()
        desk.received(1, listOf(alarm("b")))
        assertTrue(shouldSound(desk.state.value))
        desk.acknowledge("b")
        assertFalse(shouldSound(desk.state.value))
        runCurrent()
        desk.connected()
        desk.received(1, listOf(alarm("b")))
        assertFalse("still telling the server", shouldSound(desk.state.value))
        server.next = { _, _ -> Answer(2, alarm("b", responding = true), null) }
        advanceTimeBy(2_100)
        assertEquals(emptySet<String>(), desk.state.value.telling)
        desk.received(1, listOf(alarm("b")))
        assertFalse("an older list", shouldSound(desk.state.value))
        assertTrue(desk.state.value.others.single().responding)
        desk.received(3, listOf(alarm("c"), alarm("b", responding = true)))
        assertTrue(shouldSound(desk.state.value))
    }

    @Test
    fun `an acknowledgement is tried again until the alarm ends`() = runTest {
        val desk = desk()
        desk.received(1, listOf(alarm("b")))
        desk.acknowledge("b")
        desk.acknowledge("b")
        runCurrent()
        assertEquals(listOf("alarms/b/acknowledge"), server.asked.map { it.first })
        desk.connected()
        runCurrent()
        assertEquals(2, server.asked.size)
        desk.received(2, listOf(alarm("b", ended = Outcome.FalseAlarm)))
        advanceTimeBy(10_000)
        assertEquals(2, server.asked.size)
        assertEquals(emptySet<String>(), desk.state.value.telling)
    }

    @Test
    fun `your own alarm keeps this phone silent, and other alarms sound when it ends`() = runTest {
        val desk = desk()
        desk.received(1, listOf(alarm("b")))
        val id = active(desk)
        desk.received(6, listOf(alarm("a", "SMITH", id), alarm("b"), alarm("c", responding = true)))
        assertFalse(shouldSound(desk.state.value))
        server.next = { _, _ -> Answer(7, alarm("a", "SMITH", id, ended = Outcome.ThreatResolved), null) }
        desk.cancel(Outcome.ThreatResolved)
        assertFalse(shouldSound(desk.state.value))
        runCurrent()
        assertTrue(shouldSound(desk.state.value))
    }

    @Test
    fun `after a new connection a lower number is accepted, as when the server was restored`() = runTest {
        val desk = desk()
        desk.received(50, listOf(alarm("b")))
        desk.connected()
        desk.received(3, emptyList())
        assertEquals(emptyList<Alarm>(), desk.state.value.others)
    }

    @Test
    fun `a session that ends says whether an alarm was left unsent, and clears everything`() = runTest {
        val desk = desk()
        desk.received(1, listOf(alarm("b")))
        desk.acknowledge("b")
        desk.raise(Trigger.Button)
        runCurrent()
        assertTrue(desk.sessionEnded())
        assertEquals(DeskState(), desk.state.value)
        assertFalse(file.exists())
        server.asked.clear()
        advanceTimeBy(10_000)
        assertEquals("nothing is sent afterwards", 0, server.asked.size)
        active(desk)
        assertFalse(desk.sessionEnded())
    }
}
