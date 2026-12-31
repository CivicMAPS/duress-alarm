package com.civicmaps.duress.session

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PasswordModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val asked = mutableListOf<String>()
    private var answer: PasswordResult = PasswordResult.Changed
    private lateinit var model: PasswordModel

    @Before fun start() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val key = KeyGenerator.getInstance("AES").generateKey()
        val store = SessionStore(File(folder.root, "s")) { key }
        store.save(Session("t", "SMITH", "4821", "Example Council", "EXAMPLE"))
        model = PasswordModel(store) { token, old, new -> asked += "$token $old $new"; answer }
        fill("old", "new", "new")
    }

    @After fun stop() = Dispatchers.resetMain()

    private fun fill(vararg texts: String) = listOf(model.old, model.next, model.again).zip(texts).forEach { (f, t) -> f.setTextAndPlaceCursorAtEnd(t) }

    @Test
    fun `a change is sent once and everything typed is forgotten`() {
        model.save()
        assertEquals(listOf("t old new"), asked)
        assertTrue(model.changed)
        assertEquals("", model.old.text.toString() + model.next.text + model.again.text)
    }

    @Test
    fun `mistakes are caught before asking the server`() {
        fill("old", "new", "different")
        model.save()
        assertEquals("The two new passwords are different.", model.problem)
        fill("", "new", "new")
        model.save()
        assertEquals("Fill in all three.", model.problem)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun `an unanswered change does not claim either way`() {
        answer = PasswordResult.Failed
        model.save()
        assertTrue(model.problem!!.contains("may not have changed"))
    }
}
