package com.civicmaps.duress.alarm

import java.io.IOException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class AlarmApiTest {
    private val server = MockWebServer()
    private var token: String? = "t0ken"
    private val api by lazy { HttpAlarmApi(server.url("/"), OkHttpClient()) { token } }

    @Before fun open() = server.start()
    @After fun close() = server.close()

    private fun reply(code: Int, body: String) = server.enqueue(MockResponse(code, headersOf(), body))

    @Test
    fun `it sends the token and reads the answer, also one with something new in it`() {
        reply(200, """{"revision":4,"otherPhones":2,"alarm":{"id":"a","lastName":"SMITH","number":"4821","raisedAt":"x","endedAt":"y","outcome":"something_new","endedBy":"SMITH","phoneId":"p","responding":false,"extra":1,"responders":[{"lastName":"JONES","number":"3307","at":"z"}]}}""")
        val answer = runBlocking { api.send("alarms", mapOf("phoneId" to "p")) }
        assertEquals(Answer(4, Alarm("a", "SMITH", "4821", "x", "y", null, "SMITH", "p", false, listOf(Responder("JONES", "3307", "z"))), 2), answer)
        val request = server.takeRequest()
        assertEquals("/api/officer/alarms", request.url.encodedPath)
        assertEquals("Bearer t0ken", request.headers["Authorization"])
        assertEquals("""{"phoneId":"p"}""", request.body?.utf8())
    }

    @Test
    fun `anything but the server's own answer is a failure`() {
        reply(200, "<html>Sign in to this Wi-Fi</html>")
        reply(200, "{}")
        reply(401, "<html>Sign in to this Wi-Fi</html>")
        reply(500, """{"error":"server_problem"}""")
        repeat(4) { assertThrows(IOException::class.java) { runBlocking { api.send("alarms", emptyMap()) } } }
        token = null
        assertThrows(IOException::class.java) { runBlocking { api.send("alarms", emptyMap()) } }
        assertEquals("nothing is sent without a session", 4, server.requestCount)
    }

    @Test
    fun `each try uses a new connection, so a dead one cannot swallow them all`() {
        val body = """{"revision":1,"alarm":{"id":"a","lastName":"S","number":"1","raisedAt":"x"}}"""
        reply(200, body)
        reply(200, body)
        runBlocking { repeat(2) { api.send("alarms", emptyMap()) } }
        assertEquals(listOf(0, 0), List(2) { server.takeRequest().exchangeIndex })
    }
}
