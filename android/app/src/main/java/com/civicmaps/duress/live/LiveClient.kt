@file:OptIn(ExperimentalCoroutinesApi::class)

package com.civicmaps.duress.live

import com.civicmaps.duress.alarm.AlarmJson
import com.civicmaps.duress.alarm.AlarmNews
import com.civicmaps.duress.location.Fix
import com.civicmaps.duress.location.Places
import com.civicmaps.duress.location.PositionNews
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.SESSION_OVER
import com.civicmaps.duress.session.Session
import com.civicmaps.duress.session.SessionStore
import com.civicmaps.duress.setup.SetupItem
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

sealed interface Connection {
    /** The server answered this phone's report at [heardAt]. */
    data class Live(val heardAt: Long) : Connection
    data class Reconnecting(val since: Long) : Connection
}

/**
 * Keeps one connection to the server while an officer is signed on, and reports the phone's
 * settings over it. Only the server saying so ends the session: any other failure is retried.
 */
class LiveClient(
    private val store: SessionStore,
    server: HttpUrl,
    http: OkHttpClient,
    private val appVersion: String,
    private val readSetup: () -> Map<SetupItem, Boolean>,
    /** Milliseconds that keep counting while the phone sleeps. */
    private val clock: () -> Long,
    private val backoff: Backoff = Backoff(),
    private val reportMs: Long = 120_000,
    private val answerMs: Long = 45_000,
    /** Called with null for each new connection, then with each list of alarms, in order. */
    private val onAlarms: (AlarmNews?) -> Unit = {},
    /** Everything known about positions now, by alarm. */
    private val onPositions: (Map<String, Places>) -> Unit = {},
) {
    private enum class Nudge { Check, Reconnect }
    private sealed interface Event {
        data object Opened : Event
        class Message(val body: JsonObject) : Event
        class Lost(val refusal: JsonObject?) : Event
    }

    private val url = server.newBuilder().addPathSegments("api/officer/live").build()
    // Pings find a connection that died without a word.
    private val http = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()
    private val nudges = Channel<Nudge>(Channel.UNLIMITED)
    private val connection = MutableStateFlow<Connection>(Connection.Reconnecting(clock()))
    private val lowest = MutableStateFlow<String?>(null)
    val state: StateFlow<Connection> get() = connection
    val minAppVersion: StateFlow<String?> get() = lowest

    /** The open connection, if there is one. */
    @Volatile private var open: WebSocket? = null

    /** The first report on this connection that the server has not answered. */
    private var unansweredSince: Long? = null

    /** Something changed during a try, so the next one does not wait. */
    private var hurry = false

    /** Report now, or retry now if there is no connection. */
    fun checkNow() {
        nudges.trySend(Nudge.Check)
    }

    /** The old connection belongs to a network this phone has left. */
    fun networkChanged() {
        nudges.trySend(Nudge.Reconnect)
    }

    /** False when it cannot go out now. A connection that is stuck gets no more, or old positions would arrive late as new ones. */
    fun send(fix: Fix): Boolean {
        val socket = open?.takeIf { it.queueSize() == 0L } ?: return false
        return socket.send(
            buildJsonObject {
                put("type", "position")
                put("lat", fix.lat)
                put("lon", fix.lon)
                put("accuracy", fix.accuracy)
                put("age", (clock() - fix.at).coerceAtLeast(0))
            }.toString(),
        )
    }

    /** Reports, then waits up to [ms] for the server to answer. */
    suspend fun confirm(ms: Long) {
        val asked = clock()
        checkNow()
        withTimeoutOrNull(ms) { state.first { it is Connection.Live && it.heardAt >= asked } }
    }

    /** Runs until cancelled. */
    suspend fun run(): Nothing = store.current.collectLatest { session ->
        connection.value = Connection.Reconnecting(clock())
        backoff.reset()
        if (session != null) stayConnected(session)
    }

    private suspend fun stayConnected(session: Session) {
        while (true) {
            val ended = connect(session)
            if (ended != null) return store.clear(ended.first, ended.second)
            if (connection.value is Connection.Live) connection.value = Connection.Reconnecting(unansweredSince ?: clock())
            val wait = backoff.next()
            if (!hurry) withTimeoutOrNull(wait) { nudges.receive() }
            @Suppress("ControlFlowWithEmptyBody")
            while (nudges.tryReceive().isSuccess) {} // One new try answers them all.
        }
    }

    /** Returns when the connection is lost, or with the reason if the server ended the session. */
    private suspend fun connect(session: Session): Pair<EndReason, Long>? {
        unansweredSince = null
        hurry = false
        val events = Channel<Event>(Channel.UNLIMITED)
        val request = Request.Builder().url(url).header("Authorization", "Bearer ${session.token}").build()
        val socket = http.newWebSocket(request, Listener(events))
        try {
            var reportedAt = clock()
            fun report() {
                socket.send(readiness())
                reportedAt = clock()
                if (unansweredSince == null) unansweredSince = reportedAt
            }
            while (true) {
                // Opening has OkHttp's own time limit.
                val due = unansweredSince?.plus(answerMs) ?: if (open != null) reportedAt + reportMs else Long.MAX_VALUE
                val event = select<Any?> {
                    events.onReceive { it }
                    nudges.onReceive { it }
                    onTimeout(if (due == Long.MAX_VALUE) due else (due - clock()).coerceAtLeast(0)) { null }
                }
                when (event) {
                    null -> if (unansweredSince != null) return null else report()
                    Nudge.Reconnect -> {
                        hurry = true
                        return null
                    }
                    Nudge.Check -> if (open != null) report() else hurry = true
                    Event.Opened -> {
                        open = socket
                        hurry = false
                        onAlarms(null)
                        report()
                    }
                    is Event.Lost -> return event.refusal?.let(::ending)
                    is Event.Message -> when (event.body.text("type")) {
                        "hello", "settings" -> lowest.value = event.body.text("minAppVersion")
                        "heard" -> {
                            unansweredSince = null
                            backoff.reset()
                            connection.value = Connection.Live(clock())
                        }
                        "alarms" -> runCatching { AlarmJson.decodeFromJsonElement<AlarmNews>(event.body) }.onSuccess(onAlarms)
                        "positions" -> runCatching { AlarmJson.decodeFromJsonElement<PositionNews>(event.body).places(clock()) }.onSuccess(onPositions)
                        "signed_off" -> return ending(event.body)
                    }
                }
            }
        } finally {
            open = null
            socket.cancel()
        }
    }

    private fun ending(body: JsonObject): Pair<EndReason, Long> {
        val at = runCatching { Instant.parse(body.text("at")).toEpochMilli() }.getOrDefault(System.currentTimeMillis())
        return EndReason.of(body.text("reason")) to at
    }

    private fun readiness(): String {
        val setup = readSetup()
        return buildJsonObject {
            put("type", "readiness")
            putJsonObject("setup") { SetupItem.entries.forEach { put(it.key, setup[it] == true) } }
            put("appVersion", appVersion)
        }.toString()
    }

    private class Listener(private val events: Channel<Event>) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = post(Event.Opened)
        override fun onMessage(webSocket: WebSocket, text: String) {
            parse(text)?.let { post(Event.Message(it)) }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
            post(Event.Lost(null))
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            // A Wi-Fi sign-in page can also answer 401. Only the server's own words end a session.
            val said = if (response?.code == 401) runCatching { response.body.string() }.getOrNull()?.let(::parse) else null
            post(Event.Lost(said?.takeIf { it.text("error") in SESSION_OVER }))
        }
        private fun post(event: Event) {
            events.trySend(event)
        }
    }
}

private fun parse(text: String) = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
private fun JsonObject.text(name: String) = runCatching { this[name]?.jsonPrimitive?.content }.getOrNull()
