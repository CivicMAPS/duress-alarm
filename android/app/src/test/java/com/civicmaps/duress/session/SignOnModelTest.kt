package com.civicmaps.duress.session

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SignOnModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val session = Session("t", "SMITH", "4821", "Example Council", "EXAMPLE")
    private val asked = mutableListOf<List<String?>>()
    private var answer: suspend () -> SignOnResult = { SignOnResult.Ok(session) }
    private lateinit var store: SessionStore
    private lateinit var model: SignOnModel

    @Before fun start() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val key = KeyGenerator.getInstance("AES").generateKey()
        store = SessionStore(File(folder.root, "s")) { key }
        model = SignOnModel(store) { code, login, password, new -> asked += listOf(code, login, password, new); answer() }
        model.code.setTextAndPlaceCursorAtEnd("EXAMPLE")
        model.login.setTextAndPlaceCursorAtEnd("4821")
        model.password.setTextAndPlaceCursorAtEnd("temporary one")
    }

    @After fun stop() = Dispatchers.resetMain()

    @Test
    fun `signing on saves the session and forgets the password`() {
        model.signOn()
        assertEquals(session, store.current.value)
        assertEquals("", model.password.text.toString())
    }

    @Test
    fun `two quick taps send one request`() {
        val wait = CompletableDeferred<SignOnResult>()
        answer = { wait.await() }
        model.signOn()
        assertTrue(model.busy)
        model.signOn()
        wait.complete(SignOnResult.WrongDetails)
        assertEquals(1, asked.size)
        assertFalse(model.busy)
    }

    @Test
    fun `no connection keeps everything typed`() {
        answer = { SignOnResult.NoConnection }
        model.signOn()
        assertEquals("No connection to the server. This phone cannot send or receive alarms.", model.problem)
        assertEquals(listOf("EXAMPLE", "4821", "temporary one"), listOf(model.code, model.login, model.password).map { it.text.toString() })
    }

    @Test
    fun `wrong details keep the number and clear the password`() {
        answer = { SignOnResult.WrongDetails }
        model.signOn()
        assertEquals("4821", model.login.text.toString())
        assertEquals("", model.password.text.toString())
        assertTrue("password" in model.problem!!)
    }

    @Test
    fun `waiting time is given in minutes, rounded up`() {
        for ((seconds, words) in listOf(20 to "1 minute", 60 to "1 minute", 61 to "2 minutes")) {
            model.password.setTextAndPlaceCursorAtEnd("again")
            answer = { SignOnResult.TooManyTries(seconds) }
            model.signOn()
            assertTrue(model.problem, model.problem!!.contains("in $words."))
        }
    }

    @Test
    fun `an empty field is pointed out without asking the server`() {
        model.password.setTextAndPlaceCursorAtEnd("")
        model.signOn()
        assertTrue(asked.isEmpty())
        assertEquals("Fill in all three.", model.problem)
    }

    @Test
    fun `a temporary password leads to choosing a new one`() {
        answer = { SignOnResult.NewPasswordNeeded }
        model.signOn()
        assertTrue(model.choosing)
        assertNull(model.problem)
        model.newPassword.setTextAndPlaceCursorAtEnd("four unrelated words")
        model.newAgain.setTextAndPlaceCursorAtEnd("four unrelated word")
        model.signOn()
        assertEquals("The two passwords are different.", model.problem)
        assertEquals(1, asked.size)
        model.newAgain.setTextAndPlaceCursorAtEnd("four unrelated words")
        answer = { SignOnResult.PasswordRule("Choose a password you have not just used.") }
        model.signOn()
        assertEquals("Choose a password you have not just used.", model.problem)
        assertTrue(model.choosing)
        answer = { SignOnResult.Ok(session) }
        model.signOn()
        assertEquals(listOf("EXAMPLE", "4821", "temporary one", "four unrelated words"), asked.last())
        assertFalse(model.choosing)
        assertEquals("", model.newPassword.text.toString())
    }

    @Test
    fun `going back from the new password starts again with the typed number`() {
        answer = { SignOnResult.NewPasswordNeeded }
        model.signOn()
        model.back()
        assertFalse(model.choosing)
        assertEquals("4821", model.login.text.toString())
        assertEquals("", model.password.text.toString())
    }

    @Test
    fun `the last officer's code and number are filled in again`() {
        store.save(session)
        store.clear(EndReason.SignedOff, 1)
        val next = SignOnModel(store) { _, _, _, _ -> answer() }
        assertEquals(listOf("EXAMPLE", "4821"), listOf(next.code, next.login).map { it.text.toString() })
    }

    private fun chooseNew() {
        answer = { SignOnResult.NewPasswordNeeded }
        model.signOn()
        model.newPassword.setTextAndPlaceCursorAtEnd("four unrelated words")
        model.newAgain.setTextAndPlaceCursorAtEnd("four unrelated words")
    }

    @Test
    fun `a new password saved without a reply signs on at the next try`() {
        chooseNew()
        answer = { SignOnResult.NoConnection }
        model.signOn()
        answer = { if (asked.last()[2] == "four unrelated words") SignOnResult.Ok(session) else SignOnResult.WrongDetails }
        model.signOn()
        assertEquals(session, store.current.value)
        assertEquals(listOf("EXAMPLE", "4821", "four unrelated words", null), asked.last())
    }

    @Test
    fun `after going back, the officer is told the new password may already work`() {
        chooseNew()
        answer = { SignOnResult.ServerProblem }
        model.signOn()
        model.back()
        model.password.setTextAndPlaceCursorAtEnd("temporary one")
        answer = { SignOnResult.WrongDetails }
        model.signOn()
        assertTrue(model.problem, "new password may already be saved" in model.problem!!)
        model.login.setTextAndPlaceCursorAtEnd("5000")
        model.password.setTextAndPlaceCursorAtEnd("another officer")
        model.signOn()
        assertFalse("may already be saved" in model.problem!!)
    }
}
