package com.fagbenjaenoch.payscandemo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.nio.ByteBuffer
import java.util.Random
import kotlin.math.exp
import kotlin.math.max

/** Shared helpers for the JVM tests: synthetic pictures, valid account numbers, fake models. */
object TestSupport {
  const val DIGITS = "0123456789"
  const val LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"

  private val GLYPHS: Map<Char, Array<String>> = mapOf(
    '0' to arrayOf(
      "  ######  ",
      " #### #### ",
      " ##   ### ",
      " ##  #### ",
      " ## ## ## ",
      " ####  ## ",
      " ###   ## ",
      " #### #### ",
      "  ######  ",
      "  ######  "
    ),
    '1' to arrayOf(
      "    ####  ",
      "   #####  ",
      "  ######  ",
      " ###  ##  ",
      "      ##  ",
      "      ##  ",
      "      ##  ",
      "      ##  ",
      "      ##  ",
      "      ##  ",
      "      ##  ",
      " ######## ",
      " ######## ",
      " ######## "
    ),
    '2' to arrayOf(
      "  ######  ",
      " #### #### ",
      " ##     ## ",
      "        ## ",
      "       ##  ",
      "      ##   ",
      "     ##    ",
      "    ##     ",
      "   ##      ",
      "  ##       ",
      " ##    ### ",
      " ######### ",
      " ######### ",
      " ######### "
    ),
    '3' to arrayOf(
      "  ######  ",
      " #### #### ",
      " ##     ## ",
      "        ## ",
      "      ###  ",
      "    ####   ",
      "    ####   ",
      "        ## ",
      "        ## ",
      " ##     ## ",
      " ##     ## ",
      " #### #### ",
      "  ######  ",
      "  ######  "
    ),
    '4' to arrayOf(
      "     #### ",
      "    ##### ",
      "   ###### ",
      "  ### ### ",
      " ###  ### ",
      "###   ### ",
      "##    ### ",
      "######### ",
      "######### ",
      "      ### ",
      "      ### ",
      "      ### ",
      "      ### ",
      "      ### "
    ),
    '5' to arrayOf(
      " #########",
      " #########",
      " ##       ",
      " ##       ",
      " ######## ",
      " #########",
      "        ##",
      "        ##",
      "        ##",
      " ##     ##",
      " ##     ##",
      " #### ####",
      "  ######  ",
      "  ######  "
    ),
    '6' to arrayOf(
      "  ######  ",
      " #### #### ",
      " ##     ## ",
      " ##        ",
      " ########  ",
      " ######### ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " #### #### ",
      "  ######  ",
      "  ######  "
    ),
    '7' to arrayOf(
      " #########",
      " #########",
      "       ###",
      "      ### ",
      "      ### ",
      "     ###  ",
      "     ###  ",
      "    ###   ",
      "    ###   ",
      "   ###    ",
      "   ###    ",
      "   ###    ",
      "   ###    ",
      "   ###    "
    ),
    '8' to arrayOf(
      "  ######  ",
      " #### #### ",
      " ##     ## ",
      " ##     ## ",
      " #### #### ",
      "  ######  ",
      " #### #### ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " #### #### ",
      "  ######  ",
      "  ######  "
    ),
    '9' to arrayOf(
      "  ######  ",
      " #### #### ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ######### ",
      " ########  ",
      "        ## ",
      "        ## ",
      " ##     ## ",
      " ##     ## ",
      " #### #### ",
      "  ######  ",
      "  ######  "
    ),
    'A' to arrayOf(
      "   ####   ",
      "   ####   ",
      "  ######  ",
      "  ######  ",
      " ##    ## ",
      " ##    ## ",
      " ######## ",
      " ######## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## "
    ),
    'B' to arrayOf(
      " #######  ",
      " ######## ",
      " ##    ## ",
      " ##    ## ",
      " #######  ",
      " #######  ",
      " ######## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ######## ",
      " #######  ",
      " #######  "
    ),
    'C' to arrayOf(
      "  #####   ",
      " ### ###  ",
      " ##   ##  ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##   ##  ",
      " ### ###  ",
      "  #####   ",
      "  #####   ",
      "  #####   "
    ),
    'D' to arrayOf(
      " ######   ",
      " #######  ",
      " ##   ### ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##   ### ",
      " #######  ",
      " ######   ",
      " ######   "
    ),
    'E' to arrayOf(
      " ######## ",
      " ######## ",
      " ##       ",
      " ##       ",
      " #######  ",
      " #######  ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ######## ",
      " ######## ",
      " ######## "
    ),
    'F' to arrayOf(
      " ######## ",
      " ######## ",
      " ##       ",
      " ##       ",
      " #######  ",
      " #######  ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       "
    ),
    'G' to arrayOf(
      "  #####   ",
      " ### ###  ",
      " ##   ##  ",
      " ##       ",
      " ##       ",
      " ##  #### ",
      " ##  #### ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##   ### ",
      " ### ###  ",
      "  #####   ",
      "  #####   "
    ),
    'H' to arrayOf(
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ######## ",
      " ######## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## "
    ),
    'I' to arrayOf(
      " ######## ",
      " ######## ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      " ######## ",
      " ######## "
    ),
    'J' to arrayOf(
      " ######## ",
      " ######## ",
      "     #### ",
      "     #### ",
      "     #### ",
      "     #### ",
      "     #### ",
      "     #### ",
      " ##  #### ",
      " ##  #### ",
      " ##  #### ",
      "  #####   ",
      "   ###    ",
      "   ###    "
    ),
    'K' to arrayOf(
      " ##    ## ",
      " ##   ##  ",
      " ##  ##   ",
      " ## ##    ",
      " ####     ",
      " ####     ",
      " #####    ",
      " ## ###   ",
      " ##  ##   ",
      " ##   ##  ",
      " ##   ##  ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## "
    ),
    'L' to arrayOf(
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ######## ",
      " ######## ",
      " ######## "
    ),
    'M' to arrayOf(
      " ##    ## ",
      " ###  ### ",
      " ######## ",
      " ######## ",
      " ## ### # ",
      " ##  #  # ",
      " ##     # ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## "
    ),
    'N' to arrayOf(
      " ##    ## ",
      " ###   ## ",
      " ####  ## ",
      " ##### ## ",
      " ## ##### ",
      " ##  #### ",
      " ##   ### ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## "
    ),
    'O' to arrayOf(
      "  ######  ",
      " #### #### ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " #### #### ",
      "  ######  ",
      "  ######  "
    ),
    'P' to arrayOf(
      " #######  ",
      " ######## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " #######  ",
      " ######   ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       ",
      " ##       "
    ),
    'Q' to arrayOf(
      "  ######  ",
      " #### #### ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##     ## ",
      " ##   #### ",
      " ##  ##### ",
      " ##   ###  ",
      " ##    ### ",
      " ##     ## ",
      " #### #### ",
      "  ###### # ",
      "  ###### # "
    ),
    'R' to arrayOf(
      " #######  ",
      " ######## ",
      " ##    ## ",
      " ##    ## ",
      " #######  ",
      " ######   ",
      " #####    ",
      " ## ###   ",
      " ##  ##   ",
      " ##   ##  ",
      " ##   ##  ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## "
    ),
    'S' to arrayOf(
      "  ######  ",
      " #### #### ",
      " ##     ## ",
      " ##        ",
      " #######   ",
      "  ######## ",
      "        ## ",
      "        ## ",
      "        ## ",
      " ##     ## ",
      " ##     ## ",
      " #### #### ",
      "  ######  ",
      "  ######  "
    ),
    'T' to arrayOf(
      " ######## ",
      " ######## ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   "
    ),
    'U' to arrayOf(
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " #### #### ",
      "  ######  ",
      "  ######  "
    ),
    'V' to arrayOf(
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ###  ### ",
      " ###  ### ",
      " ###  ### ",
      "  ######  ",
      "  ######  ",
      "   ####   ",
      "   ####   ",
      "    ##    ",
      "    ##    ",
      "    ##    "
    ),
    'W' to arrayOf(
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##  #  # ",
      " ## ### # ",
      " ######## ",
      " ######## ",
      " ###  ### ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## "
    ),
    'X' to arrayOf(
      " ##    ## ",
      " ##    ## ",
      " ###  ### ",
      "  ######  ",
      "   ####   ",
      "    ##    ",
      "    ##    ",
      "   ####   ",
      "  ######  ",
      " ###  ### ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## ",
      " ##    ## "
    ),
    'Y' to arrayOf(
      " ##    ## ",
      " ##    ## ",
      " ###  ### ",
      "  ######  ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   ",
      "   ####   "
    ),
    'Z' to arrayOf(
      " ######## ",
      " ######## ",
      "       ## ",
      "      ##  ",
      "     ##   ",
      "    ##    ",
      "   ##     ",
      "   ##     ",
      "  ##      ",
      " ##       ",
      " ##       ",
      " ######## ",
      " ######## ",
      " ######## "
    )
  )

  /** A valid 10-digit NUBAN for [bankCode]: the 9 serial digits plus the real check digit. */
  fun validNuban(bankCode: String, serial9: String): String =
    serial9 + NubanValidator.checkDigit(bankCode, serial9)

  fun blank(w: Int, h: Int, value: Int = 235) = GrayStrip(w, h, ByteArray(w * h) { value.toByte() })

  class Text(val text: String, val x: Int, val baseline: Int)

  /**
   * Draws dark characters on light paper using android.graphics API (with pure-Kotlin fallback for host JVM tests).
   */
  fun render(
    w: Int, h: Int, items: List<Text>, fontSize: Int = 44, paper: Int = 235, ink: Int = 25,
    gap: Int = 5, noise: Double = 0.0, contrast: Double = 1.0, seed: Long = 7,
  ): GrayStrip {
    val bitmap: Bitmap? = try {
      Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    } catch (_: Throwable) {
      null
    }

    if (bitmap != null) {
      val canvas = Canvas(bitmap)
      val backgroundPaint = Paint().apply {
        color = Color.rgb(paper, paper, paper)
      }
      canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), backgroundPaint)

      val textPaint = Paint().apply {
        isAntiAlias = true
        isSubpixelText = true
        color = Color.rgb(ink, ink, ink)
        textSize = fontSize.toFloat()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
      }

      for (item in items) {
        var x = item.x.toFloat()
        for (ch in item.text) {
          if (ch == ' ') {
            x += fontSize / 2f + gap
            continue
          }
          val charStr = ch.toString()
          canvas.drawText(charStr, x, item.baseline.toFloat(), textPaint)
          x += textPaint.measureText(charStr) + gap
        }
      }

      val rnd = Random(seed)
      val out = ByteArray(w * h)
      for (y in 0 until h) {
        for (x in 0 until w) {
          val pixel = bitmap.getPixel(x, y)
          val r = Color.red(pixel)
          val g = Color.green(pixel)
          val b = Color.blue(pixel)
          var v = (r + g + b) / 3.0
          v = paper + (v - paper) * contrast
          if (noise > 0) v += rnd.nextGaussian() * noise
          out[y * w + x] = v.toInt().coerceIn(0, 255).toByte()
        }
      }
      return GrayStrip(w, h, out)
    }

    return renderPureKotlin(w, h, items, fontSize, paper, ink, gap, noise, contrast, seed)
  }

  private fun renderPureKotlin(
    w: Int, h: Int, items: List<Text>, fontSize: Int, paper: Int, ink: Int,
    gap: Int, noise: Double, contrast: Double, seed: Long,
  ): GrayStrip {
    val pixels = DoubleArray(w * h) { paper.toDouble() }

    val glyphH = (fontSize * 0.7f).toInt().coerceAtLeast(14)
    val glyphW = (fontSize * 0.55f).toInt().coerceAtLeast(10)

    for (item in items) {
      var curX = item.x
      val baselineY = item.baseline
      val topY = baselineY - glyphH + 2

      var charIndex = 0
      for (ch in item.text) {
        if (ch == ' ') {
          curX += (fontSize * 0.4f).toInt() + gap
          continue
        }
        val glyph = GLYPHS[ch.uppercaseChar()]
        if (glyph != null) {
          val glyphHeight = glyph.size
          for (gy in 0 until glyphH) {
            val srcY = (gy * glyphHeight / glyphH).coerceIn(0, glyphHeight - 1)
            val rowStr = glyph[srcY]
            val rowLen = rowStr.length
            val py = topY + gy
            if (py !in 0 until h) continue

            for (gx in 0 until glyphW) {
              val srcX = (gx * rowLen / glyphW).coerceIn(0, rowLen - 1)
              val px = curX + gx
              if (px !in 0 until w) continue

              if (rowStr[srcX] != ' ') {
                pixels[py * w + px] = ink.toDouble()
              }
            }
          }
          val varGap = if (gap < 0 && charIndex % 2 == 1) gap + 4 else gap
          curX += glyphW + varGap
          charIndex++
        } else {
          curX += glyphW + gap
        }
      }
    }

    val rnd = Random(seed)
    val out = ByteArray(w * h)
    for (i in 0 until w * h) {
      var v = pixels[i]
      v = paper + (v - paper) * contrast
      if (noise > 0) v += rnd.nextGaussian() * noise
      out[i] = v.toInt().coerceIn(0, 255).toByte()
    }
    return GrayStrip(w, h, out)
  }

  /** The writing zone as the app sees it: 540x288, lines stacked top to bottom at x = 20. */
  fun zonePage(
    lines: List<String>, fontSize: Int = 44, step: Int = 84, firstBaseline: Int = 60,
    noise: Double = 0.0, contrast: Double = 1.0, gap: Int = 5,
  ): GrayStrip = render(
    540, 288, lines.mapIndexed { i, s -> Text(s, 20, firstBaseline + i * step) },
    fontSize = fontSize, noise = noise, contrast = contrast, gap = gap,
  )

  /** A probability vector for one character label: '0'..'9', 'A'..'Z', or '?' for junk. */
  fun probs(label: Char, confidence: Float = 0.97f): FloatArray {
    val idx = when (label) {
      in '0'..'9' -> label - '0'
      in 'A'..'Z' -> CharClasses.LETTER_BASE + (label - 'A')
      else -> CharClasses.JUNK
    }
    val rest = (1f - confidence) / (CharClasses.COUNT - 1)
    return FloatArray(CharClasses.COUNT) { if (it == idx) confidence else rest }
  }

  /** Two-way confusion, e.g. a "1" that is also a bit of an "I". */
  fun probs2(a: Char, pa: Float, b: Char, pb: Float): FloatArray {
    val p = probs(a, 0.0f)
    fun idx(c: Char) = when (c) { in '0'..'9' -> c - '0'; in 'A'..'Z' -> CharClasses.LETTER_BASE + (c - 'A'); else -> CharClasses.JUNK }
    val left = 1f - pa - pb
    val rest = left / (CharClasses.COUNT - 2)
    for (i in p.indices) p[i] = rest
    p[idx(a)] = pa
    p[idx(b)] = pb
    return p
  }

  /** Hands out one prepared probability vector per crop, in call order, and records how it was called. */
  class ScriptedModel(private val script: List<FloatArray>) : DigitModel {
    var calls = 0
    var lastBatch = 0
    var maxBatch = 0
    private var next = 0
    override fun predict(crops: List<FloatArray>): List<FloatArray> {
      calls++; lastBatch = crops.size; maxBatch = max(maxBatch, crops.size)
      return crops.map { if (next < script.size) script[next++] else probs('?') }
    }
    fun rewind() { next = 0 }
  }

  /**
   * A tiny "classifier" for integration tests: it renders every digit and letter with the same font and the
   * same segmenter, then answers by nearest template. That makes the whole reader testable on the JVM
   * (real line splitting, real segmentation, real decoding) without a TFLite runtime.
   */
  class TemplateModel(fontSize: Int = 44) : DigitModel {
    private val labels = DIGITS + LETTERS
    private val templates: List<FloatArray> = labels.map { ch ->
      val strip = render(120, 100, listOf(Text(ch.toString(), 30, 70)), fontSize = fontSize)
      val seg = DigitSegmenter.segment(strip, null)
      require(seg.crops.size == 1) { "template for $ch gave ${seg.crops.size} crops" }
      seg.crops[0]
    }

    override fun predict(crops: List<FloatArray>): List<FloatArray> = crops.map { crop ->
      val dist = DoubleArray(labels.length) { k ->
        var s = 0.0
        val t = templates[k]
        for (i in crop.indices) { val d = (crop[i] - t[i]).toDouble(); s += d * d }
        s / crop.size
      }
      val best = dist.min()
      val w = DoubleArray(labels.length) { exp(-(dist[it] - best) * 250.0) }
      val sum = w.sum()
      FloatArray(CharClasses.COUNT).also { p ->
        for (k in labels.indices) {
          val idx = if (k < 10) k else CharClasses.LETTER_BASE + (k - 10)
          p[idx] = (w[k] / sum).toFloat()
        }
      }
    }
  }

  /** Builds a luminance plane like CameraX's Y plane: [rowStride] >= width*pixelStride, padding filled with junk. */
  fun yPlane(width: Int, height: Int, rowStride: Int = width, pixelStride: Int = 1, pixel: (Int, Int) -> Int): ByteBuffer {
    val buf = ByteArray(rowStride * height) { 77 }
    for (y in 0 until height) for (x in 0 until width) buf[y * rowStride + x * pixelStride] = pixel(x, y).toByte()
    return ByteBuffer.wrap(buf)
  }
}
