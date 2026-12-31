package com.civicmaps.duress.trial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TriplePressDetectorTest {
  private val d = TriplePressDetector()
  @Test fun firesOnThirdPressInsideWindow() {
    assertFalse(d.onDown(0, 0)); assertFalse(d.onDown(700, 0)); assertTrue(d.onDown(1500, 0))
  }
  @Test fun ignoresPressesSpreadTooFar() {
    d.onDown(0, 0); d.onDown(700, 0); assertFalse(d.onDown(1501, 0))
  }
  @Test fun slidesWindowAfterAnEarlyPress() {
    d.onDown(0, 0); d.onDown(2000, 0); d.onDown(2500, 0); assertTrue(d.onDown(3000, 0))
  }
  @Test fun ignoresKeyRepeatsWhileHeld() {
    d.onDown(0, 0); for (i in 1..10) assertFalse(d.onDown(i * 50L, i))
  }
  @Test fun volumeUpResets() {
    d.onDown(0, 0); d.reset(); d.onDown(200, 0); assertFalse(d.onDown(400, 0))
  }
  @Test fun fourthPressDoesNotFireAgain() {
    d.onDown(0, 0); d.onDown(100, 0); d.onDown(200, 0); assertFalse(d.onDown(300, 0))
  }
}
