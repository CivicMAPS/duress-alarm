package com.civicmaps.duress.live

import com.civicmaps.duress.alarm.AlarmNews
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.location.Places
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.Session
import com.civicmaps.duress.session.SessionStore
import com.civicmaps.duress.setup.SetupItem
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiveClientTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val scope = CoroutineScope(Dispatchers.IO)
    private val sockets = LinkedBlockingQueue<WebSocket>()
    private val got = LinkedBlockingQueue<String>()
    private var setup = SetupItem.entries.associateWith { true }
    private var answers = true
    private lateinit var store: SessionStore
    private lateinit var client: LiveClient

    private val phone = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets.put(webSocket)
            webSocket.send("""{"type":"hello","minAppVersion":"0.0.5"}""")
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            got.put(text)
            if (answers) webSocket.send("""{"type":"heard","at":"2026-12-31T00:00:00.000Z"}""")
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
    }

    private fun accept() = server.enqueue(MockResponse.Builder().webSocketUpgrade(phone).build())
    private fun refuse(code: Int, body: String) = server.enqueue(MockResponse(code, headersOf("Content-Type", "application/json"), body))

    @Before fun open() {
        server.start()
        val key = KeyGenerator.getInstance("AES").generateKey()
        store = SessionStore(File(folder.root, "s")) { key }
        store.save(Session("t0ken", "SMITH", "4821", "Example Council", "EXAMPLE"))
    }

    @After fun close() {
        scope.cancel()
        server.close()
    }

    private fun start(reportMs: Long = 60_000, answerMs: Long = 5_000, retry: () -> Backoff = { Backoff(listOf(20)) }) {
        client = LiveClient(store, server.url("/"), OkHttpClient(), "0.1.0", { setup }, System::currentTimeMillis, retry(), reportMs, answerMs, ::heard)
        scope.launch { client.run() }
    }

    private val events = LinkedBlockingQueue<String>()
    private fun heard(news: AlarmNews?) = events.put(news?.let { "${it.revision} ${it.alarms.joinToString { a -> a.lastName }}" } ?: "connected")

    private fun <T : Any> LinkedBlockingQueue<T>.next(): T = poll(4, TimeUnit.SECONDS).also(::assertNotNull)!!
    private fun waitFor(test: (Connection) -> Boolean) = runBlocking { withTimeout(4_000) { client.state.first(test) } }

    @Test
    fun `it connects with the token, reports at once and is live when the server has heard`() {
        accept()
        start()
        waitFor { it is Connection.Live }
        val request = server.takeRequest()
        assertEquals("/api/officer/live", request.url.encodedPath)
        assertEquals("Bearer t0ken", request.headers["Authorization"])
        val sent = Json.parseToJsonElement(got.next()).jsonObject
        assertEquals(listOf("readiness", "0.1.0"), listOf("type", "appVersion").map { sent.getValue(it).jsonPrimitive.content })
        assertEquals(SetupItem.entries.associate { it.key to true }, sent.getValue("setup").jsonObject.mapValues { it.value.jsonPrimitive.boolean })
        assertEquals("0.0.5", client.minAppVersion.value)
    }

    @Test
    fun `an open connection the server never answers on is not live`() {
        answers = false
        accept()
        accept()
        start(answerMs = 150)
        got.next()
        assertTrue(client.state.value is Connection.Reconnecting)
        sockets.next()
        sockets.next() // It gave up and tried again.
    }

    @Test
    fun `a position goes over the open connection with its true age, and nowhere else`() {
        client = LiveClient(store, server.url("/"), OkHttpClient(), "0.1.0", { setup }, { 20_000 })
        val fix = Fix(0.01, 0.0717, 8f, 15_500)
        assertEquals("before connecting", false, client.send(fix))
        accept()
        scope.launch { client.run() }
        waitFor { it is Connection.Live }
        got.next()
        assertTrue(client.send(fix))
        assertEquals("""{"type":"position","lat":0.01,"lon":0.0717,"accuracy":8.0,"age":4500}""", got.next())
        store.clear(EndReason.SignedOff)
        waitFor { it is Connection.Reconnecting }
        val giveUp = System.nanoTime() + 4_000_000_000
        while (client.send(fix)) check(System.nanoTime() < giveUp)
    }

    @Test
    fun `a change is reported at once, and otherwise on a timer`() {
        accept()
        start(reportMs = 300)
        got.next()
        got.next()
        setup = setup + (SetupItem.Overlay to false)
        client.checkNow()
        assertTrue("\"overlay\":false" in generateSequence { got.next() }.take(3).joinToString())
    }

    @Test
    fun `coming back to the app asks again without dropping the connection`() {
        accept()
        start()
        waitFor { it is Connection.Live }
        got.next()
        val seen = LinkedBlockingQueue<Connection>()
        scope.launch(Dispatchers.Unconfined) { client.state.collect { seen.put(it) } }
        repeat(3) {
            client.checkNow()
            got.next()
        }
        Thread.sleep(100)
        assertTrue(seen.all { it is Connection.Live })
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `alarms are passed on in order, after word of the connection, and a strange message is skipped`() {
        accept()
        start()
        sockets.next().run {
            send("""{"type":"alarms","revision":"?"}""")
            send("""{"type":"alarms","revision":7,"alarms":[{"id":"a","lastName":"JONES","number":"3307","raisedAt":"x"}]}""")
            send("""{"type":"alarms","revision":8,"alarms":[]}""")
        }
        assertEquals(listOf("connected", "7 JONES", "8 "), List(3) { events.next() })
    }

    @Test
    fun `positions are passed on with this phone's time, and a strange one is skipped`() {
        val got = LinkedBlockingQueue<Map<String, Places>>()
        client = LiveClient(store, server.url("/"), OkHttpClient(), "0.1.0", { setup }, { 20_000 }, onPositions = got::put)
        accept()
        scope.launch { client.run() }
        val socket = sockets.poll(5, TimeUnit.SECONDS)!!
        socket.send("""{"type":"positions","alarms":"what"}""")
        socket.send("""{"type":"positions","alarms":[{"id":"a","officer":{"lat":0.01,"lon":0,"accuracy":8,"age":4500}}]}""")
        assertEquals(mapOf("a" to Places(Fix(0.01, 0.0, 8f, 15_500))), got.poll(5, TimeUnit.SECONDS))
    }

    @Test
    fun `a new lowest version arrives while connected`() {
        accept()
        start()
        sockets.next().send("""{"type":"settings","minAppVersion":"2.0.0"}""")
        runBlocking { withTimeout(4_000) { client.minAppVersion.first { it == "2.0.0" } } }
    }

    @Test
    fun `being replaced ends the session and stops trying`() {
        accept()
        start()
        sockets.next().run {
            send("""{"type":"signed_off","reason":"replaced","at":"2026-12-31T04:35:00.000Z"}""")
            close(4001, null)
        }
        runBlocking { withTimeout(4_000) { store.current.first { it == null } } }
        assertEquals(EndReason.Replaced, store.ended.value?.reason)
        assertEquals(1_798_691_700_000, store.ended.value?.at)
        Thread.sleep(200)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `a refused token ends the session with the server's reason`() {
        refuse(401, """{"error":"signed_off","reason":"disabled","at":"2026-12-31T04:35:00.000Z"}""")
        start()
        runBlocking { withTimeout(4_000) { store.current.first { it == null } } }
        assertEquals(EndReason.Disabled, store.ended.value?.reason)
    }

    @Test
    fun `any other failure keeps the session and tries again`() {
        refuse(500, """{"error":"server_problem"}""")
        refuse(401, "<html>Sign in to this Wi-Fi</html>")
        refuse(200, "")
        accept()
        start()
        waitFor { it is Connection.Live }
        assertNotNull(store.current.value)
        assertNull(store.ended.value)
    }

    @Test
    fun `reconnecting counts from when the connection was lost, not from the last try`() {
        accept()
        start()
        waitFor { it is Connection.Live }
        repeat(3) { refuse(500, "") }
        sockets.next().close(1001, null)
        val since = (waitFor { it is Connection.Reconnecting } as Connection.Reconnecting).since
        Thread.sleep(150)
        assertEquals(Connection.Reconnecting(since), client.state.value)
    }

    @Test
    fun `a network coming back retries at once`() {
        refuse(500, "")
        accept()
        start(retry = { Backoff(listOf(60_000)) })
        server.takeRequest()
        Thread.sleep(200)
        client.checkNow()
        waitFor { it is Connection.Live }
    }

    @Test
    fun `moving to another network connects again instead of trusting the old connection`() {
        accept()
        accept()
        start()
        sockets.next()
        waitFor { it is Connection.Live }
        client.networkChanged()
        sockets.next()
        waitFor { it is Connection.Live }
    }

    @Test
    fun `signing on again after signing off connects again`() {
        accept()
        accept()
        start()
        waitFor { it is Connection.Live }
        store.clear(EndReason.SignedOff)
        waitFor { it is Connection.Reconnecting }
        store.save(Session("second", "SMITH", "4821", "Example Council", "EXAMPLE"))
        waitFor { it is Connection.Live }
        server.takeRequest()
        assertEquals("Bearer second", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `waits grow to 30 seconds with a little chance added, and start again`() {
        val none = Backoff(random = object : Random() { override fun nextBits(bitCount: Int) = 0 })
        assertEquals(listOf<Long>(1000, 2000, 4000, 8000, 16000, 30000, 30000), List(7) { none.next() })
        none.reset()
        assertEquals(1000, none.next())
        val some = Backoff()
        repeat(200) { some.reset(); assertTrue(some.next() in 1000..1200) }
    }

    @Test
    fun `a connection that dies without a word counts from the first report it did not answer`() {
        accept()
        start(reportMs = 300, answerMs = 1_000, retry = { Backoff(listOf(60_000)) })
        waitFor { it is Connection.Live }
        got.next()
        answers = false
        got.next()
        val asked = System.currentTimeMillis()
        val since = (waitFor { it is Connection.Reconnecting } as Connection.Reconnecting).since
        assertTrue("${since - asked}", since - asked < 500)
    }

    @Test
    fun `a network arriving during a try is used at once`() {
        server.enqueue(MockResponse.Builder().code(500).headersDelay(2, TimeUnit.SECONDS).build())
        accept()
        start(retry = { Backoff(listOf(60_000)) })
        server.takeRequest()
        Thread.sleep(100)
        client.networkChanged()
        waitFor { it is Connection.Live }
    }

    @Test
    fun `a check asked for during a failing try is not forgotten`() {
        server.enqueue(MockResponse.Builder().code(500).headersDelay(500, TimeUnit.MILLISECONDS).build())
        accept()
        start(retry = { Backoff(listOf(60_000)) })
        server.takeRequest()
        client.checkNow()
        waitFor { it is Connection.Live }
    }
}
