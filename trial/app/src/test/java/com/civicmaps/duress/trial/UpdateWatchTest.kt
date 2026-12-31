package com.civicmaps.duress.trial

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateWatchTest {
    @Test fun `restarts a service that is off, and looks again`() =
        assertEquals(UpdateWatch.Step(restart = true, checksLeft = 3), UpdateWatch.next(wanted = true, running = false, updated = true, checksLeft = 4))

    @Test fun `restarts a service that is off even if the update has not landed`() =
        assertEquals(UpdateWatch.Step(restart = true, checksLeft = 3), UpdateWatch.next(wanted = true, running = false, updated = false, checksLeft = 4))

    @Test fun `keeps looking while the update is still on its way`() =
        assertEquals(UpdateWatch.Step(restart = false, checksLeft = 3), UpdateWatch.next(wanted = true, running = true, updated = false, checksLeft = 4))

    @Test fun `stops once the new version is running`() =
        assertEquals(UpdateWatch.Step(restart = false, checksLeft = 0), UpdateWatch.next(wanted = true, running = true, updated = true, checksLeft = 4))

    @Test fun `never goes on past the last check`() =
        assertEquals(UpdateWatch.Step(restart = true, checksLeft = 0), UpdateWatch.next(wanted = true, running = false, updated = false, checksLeft = 1))

    @Test fun `leaves a service off if the user stopped it`() =
        assertEquals(UpdateWatch.Step(restart = false, checksLeft = 0), UpdateWatch.next(wanted = false, running = false, updated = true, checksLeft = 4))
}
