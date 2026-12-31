package com.civicmaps.duress

import com.civicmaps.duress.live.Backoff
import com.civicmaps.duress.live.Connection
import com.civicmaps.duress.live.LiveClient
import com.civicmaps.duress.session.Api
import com.civicmaps.duress.session.EndReason
import com.civicmaps.duress.session.PasswordResult
import com.civicmaps.duress.session.SessionStore
import com.civicmaps.duress.session.SignOnResult
import com.civicmaps.duress.setup.SetupItem
import java.io.File
import java.net.URI
import javax.crypto.KeyGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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

    private inner class Phone(name: String) {
        var setup = SetupItem.entries.associateWith { true }
        private val key = KeyGenerator.getInstance("AES").generateKey()
        val store = SessionStore(File(folder.root, name)) { key }
        val api = Api(server.toHttpUrl(), http, "1.0.0")
        val live = LiveClient(store, server.toHttpUrl(), http, "1.0.0", { setup }, System::currentTimeMillis, Backoff(listOf(100)))

        suspend fun signOn(password: String, new: String? = null) =
            api.signOn("example", "4821", password, new).also { if (it is SignOnResult.Ok) store.save(it.session) }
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
}
