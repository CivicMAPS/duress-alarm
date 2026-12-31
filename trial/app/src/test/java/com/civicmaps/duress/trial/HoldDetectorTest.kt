package com.civicmaps.duress.trial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HoldDetectorTest {
  private val h = HoldDetector(slopPx = 20f)
  @Test fun firesOnceAfterOneSecond() {
    h.onDown(0f, 0f, 0)
    assertFalse(h.poll(999)); assertTrue(h.poll(1000)); assertFalse(h.poll(1100))
  }
  @Test fun releaseCancels() { h.onDown(0f, 0f, 0); h.onUp(); assertFalse(h.poll(1000)) }
  @Test fun dragCancels() {
    h.onDown(0f, 0f, 0); h.onMove(21f, 0f); assertTrue(h.dragging); assertFalse(h.poll(1000))
  }
  @Test fun smallShakeStillFires() { h.onDown(0f, 0f, 0); h.onMove(10f, 10f); assertTrue(h.poll(1000)) }
  /** The first phone trial read most holds as drags, because a thumb rolls while it presses. */
  @Test fun thumbRollInsideTheButtonStillFires() {
    val button = HoldDetector.forButton(sizePx = 72)
    button.onDown(0f, 0f, 0); button.onMove(25f, 20f)
    assertFalse(button.dragging); assertTrue(button.poll(1000))
  }
  @Test fun leavingTheButtonIsADrag() {
    val button = HoldDetector.forButton(sizePx = 72)
    button.onDown(0f, 0f, 0); button.onMove(37f, 0f)
    assertTrue(button.dragging); assertFalse(button.poll(1000))
  }
}
