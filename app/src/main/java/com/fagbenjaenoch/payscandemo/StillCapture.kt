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


