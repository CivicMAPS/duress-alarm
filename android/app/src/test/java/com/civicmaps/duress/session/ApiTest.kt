package com.civicmaps.duress.session

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Duration

class ApiTest {
    private val server = MockWebServer()
    private lateinit var api: Api

    @Before fun start() {
        server.start()
        api = Api(server.url("/"), OkHttpClient.Builder().callTimeout(Duration.ofMillis(700)).build(), "1.2.3")
    }

    @After fun stop() = server.close()

    private fun reply(code: Int, body: String = "") =
        server.enqueue(MockResponse(code, headersOf("Content-Type", "application/json"), body))

    private fun signOn(newPassword: String? = null) = runBlocking { api.signOn(" EXAMPLE ", " 4821 ", "a password", newPassword) }

    @Test
    fun `signing on gives the session and sends only what the server allows`() {
        reply(200, """{"token":"t0ken","officer":{"lastName":"SMITH","number":"4821"},"clientName":"Example Council","minAppVersion":"0.0.0","later":1}""")
        assertEquals(SignOnResult.Ok(Session("t0ken", "SMITH", "4821", "Example Council", "EXAMPLE")), signOn())
        val request = server.takeRequest()
        assertEquals("POST /api/officer/sign-on", "${request.method} ${request.url.encodedPath}")
        val sent = Json.parseToJsonElement(request.body!!.utf8()).jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(mapOf("code" to "EXAMPLE", "login" to "4821", "password" to "a password", "appVersion" to "1.2.3"), sent)
    }

    @Test
    fun `each refusal has its own result`() {
        reply(401, """{"error":"wrong_details"}""")
        assertEquals(SignOnResult.WrongDetails, signOn())
        reply(409, """{"error":"new_password_needed"}""")
        assertEquals(SignOnResult.NewPasswordNeeded, signOn())
        reply(400, """{"error":"password_rule","message":"Use at least 12 characters."}""")
        assertEquals(SignOnResult.PasswordRule("Use at least 12 characters."), signOn("short"))
        reply(429, """{"error":"too_many_tries","retryAfterSeconds":95}""")
        assertEquals(SignOnResult.TooManyTries(95), signOn())
    }

    @Test
    fun `anything unexpected is a server problem, not a wrong password`() {
        for ((code, body) in listOf(500 to """{"error":"server_problem"}""", 503 to "", 400 to """{"error":"bad_request"}""", 200 to "<html>", 200 to "{}", 401 to "<html>")) {
            reply(code, body)
            assertEquals("$code $body", SignOnResult.ServerProblem, signOn())
        }
    }

    @Test
    fun `silence and a refused connection are no connection`() {
        server.enqueue(MockResponse.Builder().headersDelay(5, java.util.concurrent.TimeUnit.SECONDS).build())
        assertEquals(SignOnResult.NoConnection, signOn())
        server.close()
        assertEquals(SignOnResult.NoConnection, signOn())
    }

    @Test
    fun `signing off sends the token and says whether the server knows`() {
        reply(204)
        assertTrue(runBlocking { api.signOff("t0ken") })
        assertEquals("Bearer t0ken", server.takeRequest().headers["Authorization"])
        reply(401, """{"error":"not_signed_on"}""")
        assertTrue("already ended", runBlocking { api.signOff("t0ken") })
        for ((code, body) in listOf(500 to "", 401 to "<html>Sign in to this Wi-Fi</html>")) {
            reply(code, body)
            assertFalse("$code", runBlocking { api.signOff("t0ken") })
        }
    }

    @Test
    fun `changing a password reports what went wrong`() {
        fun change() = runBlocking { api.changePassword("t0ken", "old one", "new one here") }
        reply(204)
        assertEquals(PasswordResult.Changed, change())
        reply(403, """{"error":"wrong_details"}""")
        assertEquals(PasswordResult.WrongPassword, change())
        reply(400, """{"error":"password_rule","message":"Choose another."}""")
        assertEquals(PasswordResult.Rule("Choose another."), change())
        reply(429, """{"error":"too_many_tries","retryAfterSeconds":60}""")
        assertEquals(PasswordResult.TooManyTries(60), change())
        reply(500)
        assertEquals(PasswordResult.Failed, change())
    }

    @Test
    fun `a session never prints its token`() {
        assertFalse("t0ken" in Session("t0ken", "SMITH", "4821", "Example Council", "EXAMPLE").toString())
    }
}
