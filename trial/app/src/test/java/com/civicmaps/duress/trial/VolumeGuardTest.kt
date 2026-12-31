package com.civicmaps.duress.trial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VolumeGuardTest {
    private val v = object : AlarmVolume {
        var blocked = false
        override var level = 3
            set(value) {
                if (!blocked) field = value
            }
        override val max = 15
        override val min = 1
    }
    private val saved = object : SavedVolume {
        override var value: Int? = null
    }
    private val g = VolumeGuard(v, saved)

    @Test fun raisesThenRestores() {
        g.raise(); assertEquals(15, v.level); g.restore(); assertEquals(3, v.level)
    }

    @Test fun secondRaiseKeepsOriginal() {
        g.raise(); g.raise(); g.restore(); assertEquals(3, v.level)
    }

    @Test fun restoresAfterProcessDeath() {
        g.raise(); VolumeGuard(v, saved).restore(); assertEquals(3, v.level); assertNull(saved.value)
    }

    /** Android 17 can ignore a volume change without an error. */
    @Test fun keepsOriginalUntilRestoreTakesEffect() {
        g.raise()
        v.blocked = true
        g.restore()
        assertEquals(3, saved.value)
        v.blocked = false
        g.restore()
        assertEquals(3, v.level)
        assertNull(saved.value)
    }

    /** The locked test turns the volume down, sounds the siren, then puts the tester's level back. */
    @Test fun sirenInsideAQuietTestGoesBackToQuietThenOriginal() {
        val quiet = VolumeGuard(v, object : SavedVolume { override var value: Int? = null })
        quiet.lower(); assertEquals(1, v.level)
        g.raise(); assertEquals(15, v.level)
        g.restore(); assertEquals(1, v.level)
        quiet.restore(); assertEquals(3, v.level)
    }

    @Test fun restoreWithoutRaiseDoesNothing() {
        g.restore(); assertEquals(3, v.level)
    }
}
