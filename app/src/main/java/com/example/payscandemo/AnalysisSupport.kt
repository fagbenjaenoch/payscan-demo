package com.example.payscandemo

import kotlin.math.max

/*
 * Small pure pieces that used to live inside OcrAnalyzer / MainActivity, moved out so they can be
 * unit-tested on the JVM without a camera: the box mapping, the frame throttle and the analysis intervals.
 */

/** A rectangle in PreviewView pixels. */
class ViewBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

object ViewMapping {
  /**
   * Maps a box in UPRIGHT image pixels to PreviewView pixels (FILL_CENTER: the image is scaled up until it
   * covers the view, and the overflow is cropped equally on both sides). This is the exact inverse of what
   * [StripExtractor] does, so the two must always agree.
   */
  fun imageToView(
    left: Int, top: Int, right: Int, bottom: Int,
    imageW: Int, imageH: Int, viewW: Int, viewH: Int,
  ): ViewBox? {
    if (viewW == 0 || viewH == 0 || imageW == 0 || imageH == 0) return null
    val scale = max(viewW / imageW.toFloat(), viewH / imageH.toFloat())
    val dx = (viewW - imageW * scale) / 2f
    val dy = (viewH - imageH * scale) / 2f
    return ViewBox(left * scale + dx, top * scale + dy, right * scale + dx, bottom * scale + dy)
  }
}

/** How often frames are analysed in each mode. */
object AnalysisPolicy {
  /** Minimum gap between OCR runs while actively searching for an account number. */
  const val ACTIVE_INTERVAL_MS = 400L

  /** Slower polling once a HIGH-confidence NUBAN is locked, to reduce thermal/battery load. */
  const val LOCKED_INTERVAL_MS = 900L

  /** Handwriting frames skip ML Kit and are cheap, so they can be read more often. */
  const val HANDWRITING_INTERVAL_MS = 250L

  fun minInterval(handwriting: Boolean, locked: Boolean): Long = when {
    handwriting -> HANDWRITING_INTERVAL_MS
    locked -> LOCKED_INTERVAL_MS
    else -> ACTIVE_INTERVAL_MS
  }
}

/** Lets one frame through per interval. Call from the analyzer thread only. */
class AnalysisThrottle {
  private var lastRunAt = 0L

  /** True (and the clock is restarted) when at least [minIntervalMs] has passed since the last accepted frame. */
  fun tryAcquire(now: Long, minIntervalMs: Long): Boolean {
    if (now - lastRunAt < minIntervalMs) return false
    lastRunAt = now
    return true
  }

  fun reset() { lastRunAt = 0L }
}
