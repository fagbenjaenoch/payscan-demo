package com.fagbenjaenoch.payscandemo

import org.junit.Assert.*
import org.junit.Test

class StripExtractorTest {
  private val W = 64
  private val H = 48

  /** Sensor image: dark everywhere except a bright 8x8 marker at the sensor's top-left corner. */
  private fun markerPlane(rowStride: Int = W, pixelStride: Int = 1) =
    TestSupport.yPlane(W, H, rowStride, pixelStride) { x, y -> if (x < 8 && y < 8) 250 else 10 }

  private fun full(rot: Int, buf: java.nio.ByteBuffer = markerPlane(), rowStride: Int = W, pixelStride: Int = 1): GrayStrip {
    val upW = if (rot % 180 == 0) W else H
    val upH = if (rot % 180 == 0) H else W
    return StripExtractor.extract(buf, rowStride, pixelStride, W, H, rot, upW, upH, RoiRect(0f, 0f, upW.toFloat(), upH.toFloat()), upH)!!
  }

  private fun cornerBright(s: GrayStrip, right: Boolean, bottom: Boolean): Boolean {
    val x = if (right) s.width - 3 else 2
    val y = if (bottom) s.height - 3 else 2
    return s.at(x, y) > 200
  }

  @Test fun rotation0KeepsTheMarkerTopLeft() {
    val s = full(0)
    assertTrue(cornerBright(s, right = false, bottom = false))
    assertFalse(cornerBright(s, right = true, bottom = true))
  }

  @Test fun rotation90MovesTheSensorTopLeftToTopRight() {
    val s = full(90)
    assertEquals(H, s.width); assertEquals(W, s.height)
    assertTrue(cornerBright(s, right = true, bottom = false))
  }

  @Test fun rotation180MovesTheMarkerToBottomRight() {
    assertTrue(cornerBright(full(180), right = true, bottom = true))
  }

  @Test fun rotation270MovesTheMarkerToBottomLeft() {
    val s = full(270)
    assertEquals(H, s.width)
    assertTrue(cornerBright(s, right = false, bottom = true))
  }

  @Test fun negativeAndLargeRotationsAreNormalised() {
    val a = full(270); val b = full(-90)
    assertArrayEquals(a.pixels, b.pixels)
  }

  @Test fun rowStrideAndPixelStrideDoNotChangeThePicture() {
    val plain = full(0)
    val strided = full(0, markerPlane(rowStride = W + 37), rowStride = W + 37)
    val interleaved = full(0, markerPlane(rowStride = W * 2 + 10, pixelStride = 2), rowStride = W * 2 + 10, pixelStride = 2)
    assertArrayEquals(plain.pixels, strided.pixels)
    assertArrayEquals(plain.pixels, interleaved.pixels)
  }

  @Test fun identityMappingReproducesTheSensorPixels() {
    val buf = TestSupport.yPlane(W, H) { x, y -> (x * 3 + y * 5) % 256 }
    val s = StripExtractor.extract(buf, W, 1, W, H, 0, W, H, RoiRect(0f, 0f, W.toFloat(), H.toFloat()), H)!!
    for (y in 0 until H) for (x in 0 until W) assertEquals("($x,$y)", (x * 3 + y * 5) % 256, s.at(x, y))
  }

  @Test fun roiSelectsOnlyThatPartAndKeepsItsShape() {
    val buf = TestSupport.yPlane(W, H) { x, _ -> if (x < W / 2) 20 else 230 }
    val rightHalf = StripExtractor.extract(buf, W, 1, W, H, 0, W, H, RoiRect(W / 2f + 2, 0f, W.toFloat(), H.toFloat()), 48)!!
    assertTrue(rightHalf.pixels.all { (it.toInt() and 0xFF) > 200 })
    assertEquals(48, rightHalf.height)
    assertEquals(Math.round(48f * (W / 2f - 2) / H), rightHalf.width)
  }

  @Test fun tinyOrInvalidRoiGivesNull() {
    val buf = markerPlane()
    assertNull(StripExtractor.extract(buf, W, 1, W, H, 0, W, H, RoiRect(10f, 10f, 14f, 40f), 96))
    assertNull(StripExtractor.extract(buf, W, 1, W, H, 0, 0, 0, RoiRect(0f, 0f, 10f, 10f), 96))
  }

  @Test fun roiOutsideTheImageIsClampedNotCrashing() {
    val s = StripExtractor.extract(markerPlane(), W, 1, W, H, 0, W, H, RoiRect(-50f, -50f, W + 50f, H + 50f), 48)
    assertNotNull(s)
  }
}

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

  /** The strip cut for a view box must show exactly what ViewMapping says is in that box. */
  @Test fun stripExtractorAndViewMappingAgree() {
    val w = 640; val h = 480
    val marker = intArrayOf(200, 120, 260, 160)           // in upright image pixels (rotation 0)
    val buf = TestSupport.yPlane(w, h) { x, y -> if (x in marker[0]..marker[2] && y in marker[1]..marker[3]) 240 else 15 }
    for ((viewW, viewH) in listOf(640 to 480, 400 to 300, 300 to 300, 360 to 640)) {
      val box = ViewMapping.imageToView(marker[0], marker[1], marker[2], marker[3], w, h, viewW, viewH)!!
      val strip = StripExtractor.extract(buf, w, 1, w, h, 0, viewW, viewH, RoiRect(box.left, box.top, box.right, box.bottom), 40)!!
      val mean = strip.pixels.map { it.toInt() and 0xFF }.average()
      assertTrue("view ${viewW}x$viewH: marker should fill the cut, mean=$mean", mean > 200)
    }
  }

  @Test fun intervalsPerMode() {
    assertEquals(AnalysisPolicy.HANDWRITING_INTERVAL_MS, AnalysisPolicy.minInterval(handwriting = true, locked = false))
    assertEquals(AnalysisPolicy.HANDWRITING_INTERVAL_MS, AnalysisPolicy.minInterval(handwriting = true, locked = true))
    assertEquals(AnalysisPolicy.LOCKED_INTERVAL_MS, AnalysisPolicy.minInterval(handwriting = false, locked = true))
    assertEquals(AnalysisPolicy.ACTIVE_INTERVAL_MS, AnalysisPolicy.minInterval(handwriting = false, locked = false))
    assertTrue(AnalysisPolicy.HANDWRITING_INTERVAL_MS < AnalysisPolicy.ACTIVE_INTERVAL_MS)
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
