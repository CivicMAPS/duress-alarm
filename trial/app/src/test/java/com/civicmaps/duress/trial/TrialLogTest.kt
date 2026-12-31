package com.civicmaps.duress.trial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TrialLogTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { folder.root.resolve("log.txt") }

    @Test fun newestEventComesFirstWithPhoneState() {
        val log = TrialLog(file) { 0 }
        log.add("first", "on")
        log.add("second", "locked")
        assertEquals(2, log.lines().size)
        assertTrue(log.lines().first().contains("second"))
        assertTrue(log.lines().first().contains("locked"))
    }

    @Test fun survivesRestart() {
        TrialLog(file) { 0 }.add("before restart", "off")
        assertTrue(TrialLog(file) { 0 }.lines().single().contains("before restart"))
    }

    @Test fun clearEmptiesMemoryAndDisk() {
        val log = TrialLog(file) { 0 }
        log.add("event", "on")
        log.clear()
        assertTrue(log.lines().isEmpty())
        assertTrue(TrialLog(file) { 0 }.lines().isEmpty())
    }

    @Test fun eventWithLineBreakStaysOneLine() {
        TrialLog(file) { 0 }.add("one\ntwo", "on")
        assertEquals(1, TrialLog(file) { 0 }.lines().size)
    }
}
