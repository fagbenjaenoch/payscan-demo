package com.fagbenjaenoch.payscandemo

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Reading a STILL photo (capture mode). Pure Kotlin, no Android classes.
 *
 * Handwriting: lines are found on a small copy of the picture (fast, and thin strokes survive), then every line
 * is cut from the FULL-resolution photo and read. No zones and no anchors: the photo is the zone.
 * Printed: ML Kit does the recognising (in the Android layer); [StillPrinted] picks the best number from its lines.
 */

object StripOps {
  /** Area-average shrink to [targetH] rows (never enlarges). Keeps thin pen strokes as faint-but-present ink. */
  fun shrinkToHeight(s: GrayStrip, targetH: Int): GrayStrip {
    if (s.height <= targetH) return s
    val k = s.height.toFloat() / targetH
    val tw = max(1, (s.width / k).roundToInt())
    val out = ByteArray(tw * targetH)
    for (y in 0 until targetH) {
      val y0 = floor(y * k).toInt(); val y1 = min(s.height, max(y0 + 1, ceil((y + 1) * k).toInt()))
      for (x in 0 until tw) {
        val x0 = floor(x * k).toInt(); val x1 = min(s.width, max(x0 + 1, ceil((x + 1) * k).toInt()))
        var sum = 0; var n = 0
        for (yy in y0 until y1) for (xx in x0 until x1) { sum += s.pixels[yy * s.width + xx].toInt() and 0xFF; n++ }
        out[y * tw + x] = (sum / n).toByte()
      }
    }
    return GrayStrip(tw, targetH, out)
  }

  /** Maps rows of the shrunk picture back to rows of the original. */
  fun rowsToOriginal(r: IntRange, small: GrayStrip, original: GrayStrip): IntRange {
    val k = original.height.toFloat() / small.height
    val a = floor(r.first * k).toInt().coerceIn(0, original.height - 1)
    val b = (ceil((r.last + 1) * k).toInt() - 1).coerceIn(a, original.height - 1)
    return a..b
  }
}

object StillReader {
  /** Height of the copy the lines are found on. */
  const val LINE_FINDING_HEIGHT = 480

  /** A reader for one photo: no frame averaging (there is one frame), a bigger crop budget (a whole page). */
  fun newReader(model: DigitModel) = HandwritingReader(model, averageFrames = 1, nameFrames = 1, maxCrops = 160)

  fun read(full: GrayStrip, reader: HandwritingReader, ctx: HandwritingContext = HandwritingContext()): HandwritingResult {
    val small = StripOps.shrinkToHeight(full, LINE_FINDING_HEIGHT)
    val lines = LineSplitter.bands(small).map { LineSplitter.cut(full, StripOps.rowsToOriginal(it, small, full)) }
    return reader.readLines(lines, ctx)
  }
}

object StillPrinted {
  /** Best account number among the OCR lines of one photo: checksum-verified first, then the rest. */
  fun pick(lines: List<String>): NubanCandidate? =
    NubanExtractor.extractFromLines(lines).map { it.candidate }.minByOrNull { it.confidence.ordinal }
}
