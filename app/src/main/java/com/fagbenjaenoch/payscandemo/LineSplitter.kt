package com.fagbenjaenoch.payscandemo

import kotlin.math.max
import kotlin.math.min

/**
 * Step 1 of reading the writing zone: cut it into text lines. Plain row-by-row ink counting, no
 * geometry heuristics: rows with ink form a line, empty rows separate lines. A band that is much
 * taller than its siblings (two lines whose letters touch) is cut again at its thinnest row.
 * Pure Kotlin, JVM-testable.
 */
object LineSplitter {
  /** Smallest gap of empty rows that separates two lines, as a fraction of the zone height. */
  private const val MIN_GAP = 0.012f
  /** A line must be at least this tall (fraction of zone height) to be real writing. */
  private const val MIN_LINE_H = 0.06f
  private const val MAX_LINES = 8

  /** Inclusive row ranges, top to bottom. */
  fun bands(strip: GrayStrip): List<IntRange> {
    val w = strip.width
    val h = strip.height
    val ink = DigitSegmenter.inkMask(strip)
    val rows = IntArray(h)
    for (y in 0 until h) { var c = 0; for (x in 0 until w) if (ink[y * w + x]) c++; rows[y] = c }
    // Smooth over 3 rows so one thin gap inside a letter does not cut a line.
    val sm = IntArray(h) { y -> (rows[max(0, y - 1)] + rows[y] + rows[min(h - 1, y + 1)]) }
    val peak = sm.max()
    if (peak < 6) return emptyList()
    val on = BooleanArray(h) { sm[it] >= max(3, peak / 40) }

    val minGap = max(2, (MIN_GAP * h).toInt())
    val raw = ArrayList<IntRange>()
    var y = 0
    while (y < h) {
      if (!on[y]) { y++; continue }
      var e = y
      var lastOn = y
      while (e < h && (on[e] || e - lastOn <= minGap)) { if (on[e]) lastOn = e; e++ }
      raw += y..lastOn
      y = lastOn + 1
    }
    val minH = max(5, (MIN_LINE_H * h).toInt())
    var bands = raw.filter { it.last - it.first + 1 >= minH }
    if (bands.isEmpty()) return emptyList()

    // Cut bands that look like two stacked lines whose letters touch: clearly taller than the shortest
    // band AND a real valley (thin row of ink) somewhere in the middle of it.
    val ref = bands.minOf { it.last - it.first + 1 }
    val out = ArrayList<IntRange>()
    for (b in bands) {
      val bh = b.last - b.first + 1
      var cutAt = -1
      if (bands.size >= 2 && bh >= 1.4 * ref && bh >= 2 * minH) {
        val lo = b.first + (bh * 0.3).toInt()
        val hi = b.first + (bh * 0.7).toInt()
        var cut = lo
        for (r in lo..hi) if (sm[r] < sm[cut]) cut = r
        val mean = (b.first..b.last).sumOf { sm[it] }.toDouble() / bh
        if (sm[cut] < 0.3 * mean) cutAt = cut
      }
      if (cutAt >= 0) { out += b.first..cutAt; out += (cutAt + 1)..b.last } else out += b
    }
    return out.take(MAX_LINES)
  }

  /** Cuts rows [band] out of [strip], with a little padding above and below. */
  fun cut(strip: GrayStrip, band: IntRange): GrayStrip {
    val bh = band.last - band.first + 1
    val pad = max(2, bh / 6)
    val y0 = max(0, band.first - pad)
    val y1 = min(strip.height - 1, band.last + pad)
    val h = y1 - y0 + 1
    val out = ByteArray(strip.width * h)
    System.arraycopy(strip.pixels, y0 * strip.width, out, 0, out.size)
    return GrayStrip(strip.width, h, out)
  }
}
