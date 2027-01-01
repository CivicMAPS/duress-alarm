package com.civicmaps.duress

import com.civicmaps.duress.alarm.Alarm
import com.civicmaps.duress.alarm.AlarmDesk
import com.civicmaps.duress.alarm.DeskState
import com.civicmaps.duress.alarm.HttpAlarmApi
import com.civicmaps.duress.alarm.Outcome
import com.civicmaps.duress.alarm.Own
import com.civicmaps.duress.alarm.Trigger
import com.civicmaps.duress.alarm.shouldSound
import com.civicmaps.duress.alarm.unanswered
import com.civicmaps.duress.live.Backoff
import com.civicmaps.duress.live.Connection
import com.civicmaps.duress.live.LiveClient
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.location.Places
import com.civicmaps.duress.location.Way
import com.civicmaps.duress.session.Api
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.PasswordResult
import com.civicmaps.duress.session.SessionStore
import com.civicmaps.duress.session.SignOnResult
import com.civicmaps.duress.setup.SetupItem
import java.io.File
import java.net.URI
import java.util.concurrent.CopyOnWriteArraySet
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Run with end-to-end.sh, which starts the server. */
class EndToEndTest {
    @get:Rule val folder = TemporaryFolder()
    private val server: String = System.getProperty("duress.server").orEmpty()
    private val http = OkHttpClient()

    private inner class Phone(name: String, private val number: String = "4821", scope: CoroutineScope? = null) {
        var setup = SetupItem.entries.associateWith { true }
        private val key = KeyGenerator.getInstance("AES").generateKey()
        val store = SessionStore(File(folder.root, name)) { key }
        val api = Api(server.toHttpUrl(), http, "1.0.0")
        val desk = scope?.let { AlarmDesk(File(folder.root, "$name.alarm"), HttpAlarmApi(server.toHttpUrl(), http) { store.current.value?.token }, it) }

        /** Every alarm that would have made this phone sound. */
        val sounded = CopyOnWriteArraySet<String>()
        val live = LiveClient(
            store, server.toHttpUrl(), http, "1.0.0", { setup }, System::currentTimeMillis, Backoff(listOf(100)),
            onAlarms = { news ->
                if (news == null) desk?.connected() else desk?.received(news)
                desk?.state?.value?.let { if (shouldSound(it)) sounded += unanswered(it).map(Alarm::id) }
            },
            onPositions = { places.value = it },
        )
        val places = MutableStateFlow(emptyMap<String, Places>())
        suspend fun places(alarm: String, check: (Places) -> Boolean) = places.first { it[alarm]?.let(check) ?: false }.getValue(alarm)

        /** In the open ocean. */
        fun at(lat: Double) = assertTrue(live.send(Fix(lat, 0.0717, 8f, System.currentTimeMillis())))

        suspend fun signOn(password: String, new: String? = null) =
            api.signOn("example", number, password, new).also { if (it is SignOnResult.Ok) store.save(it.session) }
        suspend fun desk(check: (DeskState) -> Boolean) = desk!!.state.first(check)
        suspend fun connected() = live.state.first { it is Connection.Live }
    }

    /** What the administrator sees. */
    private fun look(path: String = "") = URI(System.getProperty("duress.look") + path).toURL().readText()
    private suspend fun until(expected: String) {
        while (look() != expected) delay(50)
    }

    @Test
    fun `a shift, from a temporary password to a second phone taking over`() {
        assumeTrue("Run end-to-end.sh", server.isNotEmpty())
        runBlocking(Dispatchers.IO) {
            withTimeout(40_000) {
                coroutineScope {
                    val first = Phone("first")
                    assertEquals(SignOnResult.WrongDetails, first.signOn("not the password"))
                    assertEquals(SignOnResult.NewPasswordNeeded, first.signOn("temporary password"))
                    assertTrue(first.signOn("temporary password", "short") is SignOnResult.PasswordRule)
                    assertTrue(first.signOn("temporary password", "four unrelated words") is SignOnResult.Ok)
                    assertEquals("SMITH", first.store.current.value?.lastName)

                    launch { first.live.run() }
                    first.connected()
                    until("ready")
                    first.setup += SetupItem.Overlay to false
                    first.live.checkNow()
                    until("not_ready overlay")

                    look("restart")
                    val restarted = System.currentTimeMillis()
                    first.live.state.first { it is Connection.Live && it.heardAt >= restarted }

                    val token = first.store.current.value!!.token
                    assertEquals(PasswordResult.WrongPassword, first.api.changePassword(token, "temporary password", "another four words"))
                    assertEquals(PasswordResult.Changed, first.api.changePassword(token, "four unrelated words", "another four words"))
                    first.live.confirm(5_000)
                    assertTrue("a password change keeps the phone signed on", first.live.state.value is Connection.Live)

                    val second = Phone("second")
                    assertEquals(SignOnResult.WrongDetails, second.signOn("four unrelated words"))
                    assertTrue(second.signOn("another four words") is SignOnResult.Ok)
                    launch { second.live.run() }
                    second.connected()
                    first.store.current.first { it == null }
                    assertEquals(EndReason.Replaced, first.store.ended.value?.reason)
                    until("ready")

                    assertTrue(second.api.signOff(second.store.current.value!!.token))
                    until("signed_off")
                    // The server's word, not this phone's, ends it here.
                    second.live.networkChanged()
                    second.store.current.first { it == null }
                    assertEquals(EndReason.SignedOff, second.store.ended.value?.reason)
                    coroutineContext.cancelChildren()
                }
            }
        }
    }

    @Test
    fun `an alarm reaches the other phone, through a restart and a server that is away`() {
        assumeTrue("Run end-to-end.sh", server.isNotEmpty())
        runBlocking(Dispatchers.IO) {
            withTimeout(40_000) {
                coroutineScope {
                    val (smith, jones) = listOf(Phone("smith", "4821", this), Phone("jones", "3307", this)).onEach {
                        val first = it.signOn("temporary password", "four unrelated words")
                        // The other test may have run first and left this officer a password of its own.
                        if (first !is SignOnResult.Ok) assertTrue(it.signOn("another four words") is SignOnResult.Ok)
                        launch { it.live.run() }
                        it.connected()
                    }

                    smith.desk!!.raise(Trigger.Volume)
                    val sent = smith.desk { it.own is Own.Active }.own as Own.Active
                    assertEquals(1, sent.alarm.otherPhones)
                    assertEquals("SMITH", unanswered(jones.desk(::shouldSound)).single().lastName)
                    jones.desk!!.acknowledge(sent.alarm.id)
                    jones.desk { s -> s.telling.isEmpty() && s.others.single().responding }
                    smith.desk { s -> (s.own as? Own.Active)?.alarm?.responders?.singleOrNull()?.lastName == "JONES" }

                    // Both move, and each sees the other do it.
                    smith.at(0.01)
                    assertEquals(0.0717, jones.places(sent.alarm.id) { it.officer?.lat == 0.01 }.officer!!.lon, 0.0)
                    jones.at(0.02)
                    assertEquals(1_110.0, smith.places(sent.alarm.id) { "3307" in it.coming }.coming.getValue("3307").metres.toDouble(), 10.0)
                    val way = Way(360, 1_400, walk = false)
                    assertEquals("the way there, for the map", way to "??_ibE_ibE", jones.places(sent.alarm.id) { it.route != null }.route!!.run { this.way to line })
                    assertEquals(way, smith.places(sent.alarm.id) { it.coming["3307"]?.way != null }.coming.getValue("3307").way)
                    assertEquals("1", look("routes"))
                    smith.at(0.019)
                    jones.places(sent.alarm.id) { it.officer?.lat == 0.019 }
                    smith.places(sent.alarm.id) { it.coming["3307"]!!.metres < 200 }
                    assertTrue("only the officer in trouble sees the responders", jones.places.value.getValue(sent.alarm.id).coming.isEmpty())
                    assertEquals("2", look("positions"))

                    val restarted = System.currentTimeMillis()
                    look("restart")
                    for (phone in listOf(smith, jones)) phone.live.state.first { it is Connection.Live && it.heardAt >= restarted }
                    assertEquals(sent.alarm.id, (smith.desk.state.value.own as Own.Active).alarm.id)
                    assertTrue("still answered, so still quiet", jones.desk.state.value.others.single().responding)
                    smith.at(0.018)
                    jones.places(sent.alarm.id) { it.officer?.lat == 0.018 }

                    // Cancelled while the server is away.
                    look("stop")
                    smith.desk.cancel(Outcome.ThreatResolved)
                    look("start")
                    assertEquals(Outcome.ThreatResolved, smith.desk { it.own == null }.ended?.outcome)
                    jones.desk { s -> s.others.single().outcome == Outcome.ThreatResolved }
                    for (phone in listOf(smith, jones)) phone.places.first { it.isEmpty() }
                    while (look("positions") != "0" || look("routes") != "0") delay(50)
                    smith.desk.seen()

                    // Raised while it is away.
                    look("stop")
                    smith.desk.raise(Trigger.Button)
                    delay(500)
                    assertTrue("never shown as sent", smith.desk.state.value.own is Own.Sending)
                    look("start")
                    val late = (smith.desk { it.own is Own.Active }.own as Own.Active).alarm
                    jones.desk { s -> unanswered(s).any { it.id == late.id } }
                    smith.desk.cancel(Outcome.FalseAlarm)
                    jones.desk { !shouldSound(it) }
                    smith.desk { it.own == null }
                    smith.desk.seen()

                    // Both raised and cancelled while it is away: recorded, and nobody is alerted.
                    look("stop")
                    smith.desk.raise(Trigger.Button)
                    smith.desk.cancel(Outcome.ActivatedInError)
                    look("start")
                    val never = smith.desk { it.own == null }.ended!!
                    assertEquals(Outcome.ActivatedInError, never.outcome)
                    jones.desk { s -> s.others.any { it.id == never.id } }
                    assertEquals(setOf(sent.alarm.id, late.id), jones.sounded.toSet())
                    coroutineContext.cancelChildren()
                }
            }
        }
    }
}
