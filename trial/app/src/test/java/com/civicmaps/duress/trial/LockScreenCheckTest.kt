package com.civicmaps.duress.trial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockScreenCheckTest {
    /** Round 5: the siren played with the screen off, but the alarm screen never appeared. */
    @Test fun `opens the alarm screen itself if Android has not`() {
        assertTrue(alarmScreenMissing(phone = "off", shown = false))
        assertTrue(alarmScreenMissing(phone = "locked", shown = false))
    }

    @Test fun `leaves it alone if it is showing or the phone is in use`() {
        assertFalse(alarmScreenMissing(phone = "locked", shown = true))
        assertFalse(alarmScreenMissing(phone = "on", shown = false))
    }
}
