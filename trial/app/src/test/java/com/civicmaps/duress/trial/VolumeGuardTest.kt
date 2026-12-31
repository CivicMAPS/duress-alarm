package com.civicmaps.duress.trial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VolumeGuardTest {
    private val v = object : AlarmVolume {
        override var level = 3
        override val max = 15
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

    @Test fun restoreWithoutRaiseDoesNothing() {
        g.restore(); assertEquals(3, v.level)
    }
}
