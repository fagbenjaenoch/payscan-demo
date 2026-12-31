package com.fagbenjaenoch.payscandemo

import kotlin.math.max
import kotlin.math.roundToInt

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

  /**
   * The part of an UPRIGHT image that a FILL_CENTER view actually shows (the rest is cropped off).
   * A still photo is cut to this rectangle so that "what the user saw" and "what is scanned" are the same pixels.
   */
  fun visibleImageRect(imageW: Int, imageH: Int, viewW: Int, viewH: Int): ImageRect? {
    if (viewW <= 0 || viewH <= 0 || imageW <= 0 || imageH <= 0) return null
    val scale = max(viewW / imageW.toFloat(), viewH / imageH.toFloat())
    val w = (viewW / scale).coerceAtMost(imageW.toFloat())
    val h = (viewH / scale).coerceAtMost(imageH.toFloat())
    val l = ((imageW - w) / 2f).toInt().coerceIn(0, imageW - 1)
    val tp = ((imageH - h) / 2f).toInt().coerceIn(0, imageH - 1)
    return ImageRect(l, tp, (l + w).roundToInt().coerceIn(l + 1, imageW), (tp + h).roundToInt().coerceIn(tp + 1, imageH))
  }
}

/** A rectangle in image pixels; [right] and [bottom] are exclusive. */
class ImageRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
  val width get() = right - left
  val height get() = bottom - top
}

/** How often frames are analysed in each mode. */
object AnalysisPolicy {
  /** Minimum gap between OCR runs while actively searching for an account number. */
  const val ACTIVE_INTERVAL_MS = 400L

  /** Slower polling once a HIGH-confidence NUBAN is locked, to reduce thermal/battery load. */
  const val LOCKED_INTERVAL_MS = 900L

  /** Handwriting runs PaddleOCR det + rec, so throttle slightly more than the printed fast path. */
  const val HANDWRITING_INTERVAL_MS = 500L

  fun minInterval(handwriting: Boolean, locked: Boolean): Long = when {
    locked -> LOCKED_INTERVAL_MS
    handwriting -> HANDWRITING_INTERVAL_MS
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

object Luma {
  /** Brightness 0..255 of an ARGB pixel (BT.601 weights in integer maths, no floats per pixel). */
  fun of(argb: Int): Int {
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    return (r * 77 + g * 151 + b * 28) shr 8
  }
}
