package com.civicmaps.duress.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggersTest {
    private val presses = TriplePressDetector()
    private val hold = HoldDetector(reachPx = 36f)

    @Test
    fun `three separate presses within a second and a half`() {
        assertFalse(presses.onDown(0))
        assertFalse(presses.onDown(700))
        assertTrue(presses.onDown(1500))
    }

    @Test
    fun `presses spread too far do nothing, and the window moves along`() {
        assertEquals(listOf(false, false, false, true), listOf(0L, 2000L, 2500L, 3000L).map(presses::onDown))
        presses.onDown(5000)
        presses.onDown(5700)
        assertFalse(presses.onDown(6501))
    }

    @Test
    fun `volume up, or a fourth press, does not count`() {
        presses.onDown(0)
        presses.reset()
        presses.onDown(200)
        assertFalse(presses.onDown(400))
        assertTrue(presses.onDown(500))
        assertFalse(presses.onDown(600))
    }

    @Test
    fun `a hold fires once after one second`() {
        hold.onDown(0f, 0f, 0)
        assertFalse(hold.poll(999))
        assertTrue(hold.poll(1000))
        assertFalse(hold.poll(1100))
    }

    @Test
    fun `letting go or leaving the button stops a hold, a rolling thumb does not`() {
        hold.onDown(0f, 0f, 0)
        hold.onUp()
        assertFalse(hold.poll(1000))
        hold.onDown(0f, 0f, 2000)
        hold.onMove(25f, 20f)
        assertFalse(hold.dragging)
        assertTrue(hold.poll(3000))
        hold.onDown(0f, 0f, 4000)
        hold.onMove(37f, 0f)
        assertTrue(hold.dragging)
        assertFalse(hold.poll(5000))
    }

    @Test
    fun `a dragged button goes to the nearest edge`() {
        // A 100 by 200 screen with a button of 20: it can move 80 across and 180 down.
        assertEquals(Place(1f, 0.5f), nearestEdge(70, 90, 80, 180))
        assertEquals(Place(0f, 0.5f), nearestEdge(10, 90, 80, 180))
        assertEquals(Place(0.5f, 0f), nearestEdge(40, 5, 80, 180))
        assertEquals(Place(0.5f, 1f), nearestEdge(40, 179, 80, 180))
        assertEquals("dragged past the corner", Place(1f, 1f), nearestEdge(99, 300, 80, 180))
    }
}
