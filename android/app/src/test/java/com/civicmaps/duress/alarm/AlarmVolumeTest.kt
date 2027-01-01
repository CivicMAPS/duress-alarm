package com.civicmaps.duress.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlarmVolumeTest {
    private val phone = object : AlarmVolume {
        var blocked = false
        override var level = 3
            set(value) {
                if (!blocked) field = value
            }
        override val max = 15
    }
    private val saved = object : SavedVolume {
        override var value: Int? = null
    }
    private val guard = VolumeGuard(phone, saved)

    @Test
    fun `it goes to full and back to the officer's own level, also when raised twice`() {
        guard.raise()
        assertEquals(15, phone.level)
        guard.raise()
        guard.restore()
        assertEquals(3, phone.level)
    }

    @Test
    fun `the level comes back after the app was stopped mid-siren`() {
        guard.raise()
        VolumeGuard(phone, saved).restore()
        assertEquals(3, phone.level)
        assertNull(saved.value)
    }

    @Test
    fun `Android 17 can ignore a change without an error, so the level is kept until it takes`() {
        guard.raise()
        phone.blocked = true
        guard.restore()
        assertEquals(3, saved.value)
        phone.blocked = false
        guard.restore()
        assertEquals(3, phone.level)
        assertNull(saved.value)
    }

    @Test
    fun `nothing changes without a siren`() {
        guard.restore()
        assertEquals(3, phone.level)
    }
}
