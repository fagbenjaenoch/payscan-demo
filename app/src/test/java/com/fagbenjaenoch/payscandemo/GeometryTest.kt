package com.fagbenjaenoch.payscandemo

import org.junit.Assert.*
import org.junit.Test

class AnalysisSupportTest {
  @Test fun viewMappingIsIdentityWhenShapesMatch() {
    val b = ViewMapping.imageToView(10, 20, 30, 40, 640, 480, 640, 480)!!
    assertEquals(10f, b.left, 0.01f); assertEquals(40f, b.bottom, 0.01f)
  }

  @Test fun viewMappingScalesAndCropsLikeFillCenter() {
    // 640x480 image in a 300x300 view: scale = 300/480, image is cropped left and right.
    val scale = 300f / 480f
    val dx = (300 - 640 * scale) / 2f
    val b = ViewMapping.imageToView(320, 240, 400, 300, 640, 480, 300, 300)!!
    assertEquals(320 * scale + dx, b.left, 0.01f)
    assertEquals(240 * scale, b.top, 0.01f)
    assertTrue("centre of the image maps to the centre of the view", Math.abs(ViewMapping.imageToView(320, 240, 320, 240, 640, 480, 300, 300)!!.left - 150f) < 0.01f)
  }

  @Test fun viewMappingRejectsEmptySizes() {
    assertNull(ViewMapping.imageToView(0, 0, 1, 1, 0, 480, 100, 100))
    assertNull(ViewMapping.imageToView(0, 0, 1, 1, 640, 480, 0, 100))
  }

  @Test fun intervalsPerMode() {
    assertEquals(AnalysisPolicy.HANDWRITING_INTERVAL_MS, AnalysisPolicy.minInterval(handwriting = true, locked = false))
    assertEquals(AnalysisPolicy.LOCKED_INTERVAL_MS, AnalysisPolicy.minInterval(handwriting = true, locked = true))
    assertEquals(AnalysisPolicy.LOCKED_INTERVAL_MS, AnalysisPolicy.minInterval(handwriting = false, locked = true))
    assertEquals(AnalysisPolicy.ACTIVE_INTERVAL_MS, AnalysisPolicy.minInterval(handwriting = false, locked = false))
    assertTrue(AnalysisPolicy.HANDWRITING_INTERVAL_MS > AnalysisPolicy.ACTIVE_INTERVAL_MS)
    assertTrue(AnalysisPolicy.LOCKED_INTERVAL_MS > AnalysisPolicy.ACTIVE_INTERVAL_MS)
  }

  @Test fun throttleLetsOneFrameThroughPerInterval() {
    val t = AnalysisThrottle()
    assertTrue(t.tryAcquire(1000, 400))
    assertFalse(t.tryAcquire(1200, 400))
    assertFalse(t.tryAcquire(1399, 400))
    assertTrue(t.tryAcquire(1400, 400))
    assertFalse(t.tryAcquire(1500, 400))
  }

  @Test fun throttleResetOpensTheGate() {
    val t = AnalysisThrottle()
    t.tryAcquire(5000, 400)
    t.reset()
    assertTrue(t.tryAcquire(5001, 400))
  }
}
