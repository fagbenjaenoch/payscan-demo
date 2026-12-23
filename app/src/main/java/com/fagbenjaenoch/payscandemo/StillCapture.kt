package com.fagbenjaenoch.payscandemo

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy

/*
 * Android-only helpers for capture mode (everything else about still photos is pure Kotlin in StillReader.kt).
 */

/**
 * Turns a captured JPEG into an upright bitmap that holds ONLY what the preview box showed
 * (the preview crops the camera image, FILL_CENTER; the still is cut to the same pixels, so what the user saw
 * is exactly what is scanned). Always closes the [ImageProxy]. Needs CameraX 1.3+ for toBitmap().
 */
fun ImageProxy.toViewBitmap(viewW: Int, viewH: Int): Bitmap {
  try {
    val raw = toBitmap()
    val rot = imageInfo.rotationDegrees
    val upright = if (rot == 0) raw else {
      val m = Matrix().apply { postRotate(rot.toFloat()) }
      Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
    }
    val r = ViewMapping.visibleImageRect(upright.width, upright.height, viewW, viewH) ?: return upright
    if (r.width == upright.width && r.height == upright.height) return upright
    val cropped = Bitmap.createBitmap(upright, r.left, r.top, r.width, r.height)
    if (cropped !== upright) upright.recycle()
    return cropped
  } finally {
    close()
  }
}

/** Greyscale copy, one row at a time so no second full-size int array is needed. */
fun Bitmap.toGrayStrip(): GrayStrip {
  val w = width
  val h = height
  val out = ByteArray(w * h)
  val row = IntArray(w)
  for (y in 0 until h) {
    getPixels(row, 0, w, 0, y, w, 1)
    val base = y * w
    for (x in 0 until w) out[base + x] = Luma.of(row[x]).toByte()
  }
  return GrayStrip(w, h, out)
}
