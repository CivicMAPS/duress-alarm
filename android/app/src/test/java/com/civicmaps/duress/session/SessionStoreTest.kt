package com.civicmaps.duress.session

import java.io.File
import java.security.KeyStoreException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SessionStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var file: File
    private var key: SecretKey = newKey()
    private val session = Session("secret-token", "SMITH", "4821", "Example Council", "EXAMPLE")

    private fun newKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun open(keys: () -> SecretKey = { key }) = SessionStore(file, keys)

    @Before fun file() { file = File(folder.root, "session") }

    @Test
    fun `a session is still there after a restart, and unreadable in the file`() {
        open().save(session)
        assertEquals(session, open().current.value)
        val raw = file.readBytes().toString(Charsets.ISO_8859_1)
        for (word in listOf("secret-token", "SMITH", "4821")) assertFalse(word, word in raw)
    }

    @Test
    fun `ending keeps who it was and why, but not the token`() {
        open().run { save(session); clear(EndReason.Replaced, 1000) }
        val again = open()
        assertNull(again.current.value)
        assertEquals(Ended(EndReason.Replaced, 1000, "SMITH", "4821", "EXAMPLE"), again.ended.value)
        again.save(session)
        assertNull(again.ended.value)
    }

    @Test
    fun `a damaged file leads to sign-on, not a crash`() {
        open().save(session)
        for (damage in listOf(ByteArray(0), ByteArray(5), file.readBytes().also { it[20] = (it[20] + 1).toByte() })) {
            file.writeBytes(damage)
            val store = open()
            assertNull(store.current.value)
            store.save(session)
            assertEquals(session, open().current.value)
        }
    }

    @Test
    fun `a lost key leads to sign-on, not a crash`() {
        open().save(session)
        key = newKey()
        assertNull(open().current.value)
        assertNull(open { throw KeyStoreException("gone") }.current.value)
    }

    @Test
    fun `clearing twice keeps the first reason`() {
        open().run { save(session); clear(EndReason.Disabled, 1000); clear(EndReason.SignedOff, 2000) }
        assertEquals(EndReason.Disabled, open().ended.value?.reason)
    }

    @Test
    fun `a sign-off the server has not heard of outlives a restart and the next sign-on`() {
        val second = session.copy(token = "second-token")
        open().run { save(session); signOff(1000) }
        assertEquals(listOf("secret-token"), open().owed)
        assertEquals(EndReason.SignedOff, open().ended.value?.reason)
        open().save(second)
        open().signOff()
        assertEquals(listOf("secret-token", "second-token"), open().owed)
        open().told("secret-token")
        assertEquals(listOf("second-token"), open().owed)
        open().told("second-token")
        assertEquals(emptyList<String>(), open().owed)
    }

    @Test
    fun `the server ending a session owes it nothing`() {
        open().run { save(session); clear(EndReason.Replaced); signOff() }
        assertEquals(emptyList<String>(), open().owed)
        assertEquals(EndReason.Replaced, open().ended.value?.reason)
    }

    @Test
    fun `a session that cannot be read for a moment comes back`() {
        open().save(session)
        var ready = false
        val store = open { if (ready) key else throw KeyStoreException("not ready") }
        assertNull(store.current.value)
        assertEquals(true, store.unreadable)
        store.retry()
        assertEquals(true, store.unreadable)
        ready = true
        store.retry()
        assertEquals(session, store.current.value)
        assertFalse(store.unreadable)
    }

    @Test
    fun `signing on replaces a session that cannot be read`() {
        file.writeText("damaged")
        val store = open()
        assertEquals(true, store.unreadable)
        store.save(session)
        assertFalse(store.unreadable)
        store.retry()
        assertEquals(session, store.current.value)
    }

    @Test
    fun `a new phone has nothing to read`() = assertFalse(open().unreadable)
}
