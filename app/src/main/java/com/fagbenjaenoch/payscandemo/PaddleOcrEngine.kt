package com.fagbenjaenoch.payscandemo

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import java.nio.FloatBuffer
import java.util.Arrays
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Separate name from StripExtractor.RoiRect to avoid redeclaration collisions. */
data class PaddleRoi(val left: Float, val top: Float, val right: Float, val bottom: Float)

data class PaddleModelsConfig(
  val detAsset: String = "ppocrv6_tiny_det.onnx",
  val recAsset: String = "ppocrv6_tiny_rec.onnx",
  val dictAsset: String = "ppocrv6_tiny_dict.txt",
  val numThreads: Int = 4,
  // Verify BGR vs RGB and mean/std against inference.yml in your model bundle.
  val detIsBgr: Boolean = true,
  val recIsBgr: Boolean = true,
  val detMean: FloatArray = floatArrayOf(0.485f, 0.456f, 0.406f),
  val detStd: FloatArray = floatArrayOf(0.229f, 0.224f, 0.225f),
  val recMean: FloatArray = floatArrayOf(0.5f, 0.5f, 0.5f),
  val recStd: FloatArray = floatArrayOf(0.5f, 0.5f, 0.5f),
  val maxSourceSide: Int = 960,
  val maxDetSide: Int = 640,
  val detThresh: Float = 0.30f,
  val detBoxThresh: Float = 0.60f,
  val unclipRatio: Float = 1.5f,
  val minBoxPixels: Int = 16,
  val recHeight: Int = 48,
  val recMaxWidth: Int = 384,
  val recWidthMultiple: Int = 32,
  val useFixedRecWidth: Boolean = false,
)

enum class DecodeMode { AUTO, DIGITS_ONLY, LETTERS_ONLY }

data class PaddleLine(
  val rawText: String,
  val text: String,
  /** In PreviewView pixels (live) or input Bitmap pixels (still). */
  val box: RectF,
  val meanConfidence: Float,
  val decodedMode: DecodeMode,
)

data class PaddleScanOutput(
  val lines: List<PaddleLine>,
  val detMs: Long,
  val recMs: Long,
  val totalMs: Long,
)

/**
 * Loads PaddleOCR's character dictionary where index 0 is CTC blank.
 * Keeps literal single-space entries (" ") and builds digit/letter lookup tables for masking.
 */
class PaddleDict(tokens: List<String>) {
  private val labels = ArrayList<String>(tokens.size + 2).apply {
    add("") // index 0 = CTC blank
    addAll(tokens)
  }

  var spaceIndex: Int = -1
    private set

  val digitIds: IntArray
  val letterIds: IntArray
  val letterGroups: List<LetterPair>

  data class LetterPair(val canonical: Char, val upperId: Int, val lowerId: Int)

  init {
    val digits = ArrayList<Int>(10)
    val letters = ArrayList<Int>(52)
    val upperMap = HashMap<Char, Int>(26)
    val lowerMap = HashMap<Char, Int>(26)

    for (i in 1 until labels.size) {
      val tok = labels[i]
      if (tok == " " && spaceIndex == -1) {
        spaceIndex = i
      } else if (tok.length == 1) {
        val c = tok[0]
        when (c) {
          in '0'..'9' -> digits += i
          in 'A'..'Z' -> {
            letters += i
            upperMap[c] = i
          }
          in 'a'..'z' -> {
            letters += i
            lowerMap[c] = i
          }
        }
      }
    }
    digitIds = digits.toIntArray()
    letterIds = letters.toIntArray()

    val groups = ArrayList<LetterPair>(26)
    for (c in 'A'..'Z') {
      val u = upperMap[c] ?: -1
      val l = lowerMap[c.lowercaseChar()] ?: -1
      if (u != -1 || l != -1) groups += LetterPair(c, u, l)
    }
    letterGroups = groups
  }

  /** Appends a trailing space token when the ONNX graph uses use_space_char=true (C = dict + 2). */
  fun ensureSpaceClassIfNeeded(modelNumClasses: Int) {
    if (modelNumClasses == labels.size + 1 && spaceIndex == -1) {
      spaceIndex = labels.size
      labels += " "
    }
  }

  val size: Int get() = labels.size
  fun tokenAt(index: Int): String = if (index in labels.indices) labels[index] else ""

  companion object {
    fun fromAsset(context: Context, assetName: String): PaddleDict {
      val lines = context.assets.open(assetName).bufferedReader(Charsets.UTF_8).use { br ->
        br.readLines()
      }.filter { it.isNotEmpty() } // preserves " ", drops trailing blank EOF line
      return PaddleDict(lines)
    }
  }
}

private data class DecodedResult(val text: String, val meanConfidence: Float)

/**
 * Pure-Kotlin greedy CTC decoder for PP-OCRv6_tiny_rec (blank index = 0).
 * Accepts either post-softmax probabilities or raw logits.
 */
private class PaddleCtcDecoder(private val dict: PaddleDict) {
  private var probsScratch = FloatArray(0)
  private var mergedScratch = FloatArray(32)

  fun decode(
    recFlat: FloatArray,
    timeSteps: Int,
    numClasses: Int,
    mode: DecodeMode,
    foldCase: Boolean = true,
  ): DecodedResult {
    if (probsScratch.size != numClasses) probsScratch = FloatArray(numClasses)
    return when (mode) {
      DecodeMode.AUTO -> decodeAuto(recFlat, timeSteps, numClasses)
      DecodeMode.DIGITS_ONLY -> decodeDigits(recFlat, timeSteps, numClasses)
      DecodeMode.LETTERS_ONLY -> decodeLetters(recFlat, timeSteps, numClasses, foldCase)
    }
  }

  private fun readSliceProbs(flat: FloatArray, base: Int, numClasses: Int) {
    var sum = 0f
    var minVal = Float.MAX_VALUE
    var maxVal = -Float.MAX_VALUE
    for (c in 0 until numClasses) {
      val v = flat[base + c]
      if (v < minVal) minVal = v
      if (v > maxVal) maxVal = v
      sum += v
    }
    if (minVal >= -1e-4f && sum in 0.95f..1.05f) {
      for (c in 0 until numClasses) probsScratch[c] = max(0f, flat[base + c])
    } else {
      var expSum = 0.0
      for (c in 0 until numClasses) {
        val e = exp((flat[base + c] - maxVal).toDouble())
        probsScratch[c] = e.toFloat()
        expSum += e
      }
      val inv = (1.0 / max(expSum, 1e-12)).toFloat()
      for (c in 0 until numClasses) probsScratch[c] *= inv
    }
  }

  private fun decodeAuto(flat: FloatArray, timeSteps: Int, numClasses: Int): DecodedResult {
    val sb = StringBuilder()
    var prev = 0
    var confSum = 0f
    var emitted = 0

    for (t in 0 until timeSteps) {
      readSliceProbs(flat, t * numClasses, numClasses)
      var bestIdx = 0
      var bestP = probsScratch[0]
      for (c in 1 until numClasses) {
        val p = probsScratch[c]
        if (p > bestP) {
          bestP = p
          bestIdx = c
        }
      }
      if (bestIdx != prev && bestIdx != 0) {
        val tok = dict.tokenAt(bestIdx)
        if (tok.isNotEmpty()) {
          sb.append(tok)
          confSum += bestP
          emitted++
        }
      }
      prev = bestIdx
    }
    val text = sb.toString().trim().replace(Regex("\\s+"), " ")
    return DecodedResult(text, if (emitted > 0) confSum / emitted else 0f)
  }

  private fun decodeDigits(flat: FloatArray, timeSteps: Int, numClasses: Int): DecodedResult {
    val digits = dict.digitIds
    val spaceId = dict.spaceIndex
    val sb = StringBuilder()
    var prev = 0
    var confSum = 0f
    var emitted = 0

    for (t in 0 until timeSteps) {
      readSliceProbs(flat, t * numClasses, numClasses)
      var mass = probsScratch[0]
      if (spaceId in 0 until numClasses) mass += probsScratch[spaceId]
      for (id in digits) mass += probsScratch[id]
      val inv = 1f / max(mass, 1e-6f)

      var bestId = 0
      var bestP = probsScratch[0] * inv
      if (spaceId in 0 until numClasses) {
        val sp = probsScratch[spaceId] * inv
        if (sp > bestP) {
          bestP = sp
          bestId = spaceId
        }
      }
      for (id in digits) {
        val p = probsScratch[id] * inv
        if (p > bestP) {
          bestP = p
          bestId = id
        }
      }
      if (bestId != prev && bestId != 0) {
        sb.append(dict.tokenAt(bestId))
        confSum += bestP
        emitted++
      }
      prev = bestId
    }
    val text = sb.toString().trim().replace(Regex("\\s+"), " ")
    return DecodedResult(text, if (emitted > 0) confSum / emitted else 0f)
  }

  private fun decodeLetters(
    flat: FloatArray,
    timeSteps: Int,
    numClasses: Int,
    foldCase: Boolean,
  ): DecodedResult {
    if (!foldCase) {
      val letters = dict.letterIds
      val spaceId = dict.spaceIndex
      val sb = StringBuilder()
      var prev = 0
      var confSum = 0f
      var emitted = 0
      for (t in 0 until timeSteps) {
        readSliceProbs(flat, t * numClasses, numClasses)
        var mass = probsScratch[0]
        if (spaceId in 0 until numClasses) mass += probsScratch[spaceId]
        for (id in letters) mass += probsScratch[id]
        val inv = 1f / max(mass, 1e-6f)

        var bestId = 0
        var bestP = probsScratch[0] * inv
        if (spaceId in 0 until numClasses) {
          val sp = probsScratch[spaceId] * inv
          if (sp > bestP) {
            bestP = sp
            bestId = spaceId
          }
        }
        for (id in letters) {
          val p = probsScratch[id] * inv
          if (p > bestP) {
            bestP = p
            bestId = id
          }
        }
        if (bestId != prev && bestId != 0) {
          sb.append(dict.tokenAt(bestId))
          confSum += bestP
          emitted++
        }
        prev = bestId
      }
      val text = sb.toString().trim().replace(Regex("\\s+"), " ")
      return DecodedResult(text, if (emitted > 0) confSum / emitted else 0f)
    }

    // Fold case by summing P(UPPER) + P(lower) BEFORE argmax so c/C, o/O, s/S never split against blank.
    val groups = dict.letterGroups
    val spaceSlot = groups.size
    val blankSlot = groups.size + 1
    val totalSlots = groups.size + 2
    if (mergedScratch.size < totalSlots) mergedScratch = FloatArray(totalSlots)

    val spaceId = dict.spaceIndex
    val sb = StringBuilder()
    var prevSlot = blankSlot
    var confSum = 0f
    var emitted = 0

    for (t in 0 until timeSteps) {
      readSliceProbs(flat, t * numClasses, numClasses)
      var mass = 0f
      for (g in groups.indices) {
        val pair = groups[g]
        var v = 0f
        if (pair.upperId >= 0) v += probsScratch[pair.upperId]
        if (pair.lowerId >= 0) v += probsScratch[pair.lowerId]
        mergedScratch[g] = v
        mass += v
      }
      val spVal = if (spaceId in 0 until numClasses) probsScratch[spaceId] else 0f
      val blVal = probsScratch[0]
      mergedScratch[spaceSlot] = spVal
      mergedScratch[blankSlot] = blVal
      mass += spVal + blVal
      val inv = 1f / max(mass, 1e-6f)

      var bestSlot = blankSlot
      var bestP = blVal * inv
      val spNorm = spVal * inv
      if (spNorm > bestP) {
        bestP = spNorm
        bestSlot = spaceSlot
      }
      for (g in groups.indices) {
        val p = mergedScratch[g] * inv
        if (p > bestP) {
          bestP = p
          bestSlot = g
        }
      }
      if (bestSlot != prevSlot && bestSlot != blankSlot) {
        sb.append(if (bestSlot == spaceSlot) ' ' else groups[bestSlot].canonical)
        confSum += bestP
        emitted++
      }
      prevSlot = bestSlot
    }
    val text = sb.toString().trim().replace(Regex("\\s+"), " ")
    return DecodedResult(text, if (emitted > 0) confSum / emitted else 0f)
  }
}

/** Pure-Kotlin DBNet post-processor (8-connected components + area/perimeter unclip expansion). */
private class DbNetPostProcessor(private val config: PaddleModelsConfig) {
  private var visited = BooleanArray(0)
  private var queue = IntArray(0)

  fun extractBoxes(
    probMap: FloatArray,
    outW: Int,
    outH: Int,
    validW: Int,
    validH: Int,
    srcW: Int,
    srcH: Int,
  ): List<RectF> {
    val total = outW * outH
    if (probMap.size < total) return emptyList()
    if (visited.size < total) visited = BooleanArray(total)
    if (queue.size < total) queue = IntArray(total)
    Arrays.fill(visited, 0, total, false)

    val scaleX = srcW.toFloat() / max(1, validW)
    val scaleY = srcH.toFloat() / max(1, validH)
    val boxes = ArrayList<RectF>()

    for (sy in 0 until validH) {
      val rowOff = sy * outW
      for (sx in 0 until validW) {
        val start = rowOff + sx
        if (visited[start] || probMap[start] < config.detThresh) continue

        var head = 0
        var tail = 0
        queue[tail++] = start
        visited[start] = true

        var minX = sx
        var maxX = sx
        var minY = sy
        var maxY = sy
        var count = 0
        var probSum = 0f

        while (head < tail) {
          val idx = queue[head++]
          val px = idx % outW
          val py = idx / outW
          count++
          probSum += probMap[idx]
          if (px < minX) minX = px
          if (px > maxX) maxX = px
          if (py < minY) minY = py
          if (py > maxY) maxY = py

          for (dy in -1..1) {
            val ny = py + dy
            if (ny < 0 || ny >= validH) continue
            val nRow = ny * outW
            for (dx in -1..1) {
              if (dx == 0 && dy == 0) continue
              val nx = px + dx
              if (nx < 0 || nx >= validW) continue
              val nIdx = nRow + nx
              if (!visited[nIdx] && probMap[nIdx] >= config.detThresh) {
                visited[nIdx] = true
                queue[tail++] = nIdx
              }
            }
          }
        }

        if (count < config.minBoxPixels) continue
        if (probSum / count < config.detBoxThresh) continue

        val bw = (maxX - minX + 1).toFloat()
        val bh = (maxY - minY + 1).toFloat()
        if (min(bw, bh) < 3f) continue

        val margin = (bw * bh * config.unclipRatio) / max(1f, 2f * (bw + bh))
        val x0 = ((minX - margin) * scaleX).coerceIn(0f, (srcW - 1).toFloat())
        val y0 = ((minY - margin) * scaleY).coerceIn(0f, (srcH - 1).toFloat())
        val x1 = ((maxX + 1f + margin) * scaleX).coerceIn(x0 + 1f, srcW.toFloat())
        val y1 = ((maxY + 1f + margin) * scaleY).coerceIn(y0 + 1f, srcH.toFloat())
        boxes += RectF(x0, y0, x1, y1)
      }
    }
    return sortReadingOrder(boxes)
  }

  private fun sortReadingOrder(boxes: List<RectF>): List<RectF> {
    if (boxes.size <= 1) return boxes
    val sortedByMidY = boxes.sortedBy { it.centerY() }
    val rows = ArrayList<MutableList<RectF>>()
    for (b in sortedByMidY) {
      val grp = rows.lastOrNull { row ->
        val ref = row.first()
        abs(b.centerY() - ref.centerY()) < 0.5f * min(b.height(), ref.height())
      }
      if (grp != null) grp += b else rows += mutableListOf(b)
    }
    val out = ArrayList<RectF>(boxes.size)
    for (row in rows) {
      row.sortBy { it.left }
      out.addAll(row)
    }
    return out
  }
}

/**
 * Self-contained PaddleOCR PP-OCRv6_tiny engine backed by ONNX Runtime Mobile (CPU).
 * Create, call recognizeFrame()/recognizeBitmap(), and close() on the analyzer thread.
 */
class PaddleOcrEngine(
  context: Context,
  private val config: PaddleModelsConfig = PaddleModelsConfig(),
) : AutoCloseable {

  private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
  private val detSession: OrtSession
  private val recSession: OrtSession
  private val detInputName: String
  private val recInputName: String
  private val dict: PaddleDict
  private val decoder: PaddleCtcDecoder
  private val dbPost = DbNetPostProcessor(config)

  init {
    OrtSession.SessionOptions().apply {
      setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
      setIntraOpNumThreads(config.numThreads)
    }.use { opts ->
      val detBytes = context.assets.open(config.detAsset).use { it.readBytes() }
      val recBytes = context.assets.open(config.recAsset).use { it.readBytes() }
      detSession = env.createSession(detBytes, opts)
      recSession = env.createSession(recBytes, opts)
    }
    detInputName = detSession.inputNames.first()
    recInputName = recSession.inputNames.first()
    dict = PaddleDict.fromAsset(context, config.dictAsset)
    decoder = PaddleCtcDecoder(dict)
    Log.i(TAG, "Loaded det=${config.detAsset}, rec=${config.recAsset}, dict=${dict.size} (incl. blank)")
  }

  /** Live path: extracts [roi] in PreviewView coordinates from [imageProxy] and maps boxes back. */
  fun recognizeFrame(
    imageProxy: ImageProxy,
    viewW: Int,
    viewH: Int,
    roi: PaddleRoi = PaddleRoi(0f, 0f, viewW.toFloat(), viewH.toFloat()),
  ): PaddleScanOutput {
    if (viewW <= 0 || viewH <= 0 || imageProxy.planes.size < 3) {
      return PaddleScanOutput(emptyList(), 0L, 0L, 0L)
    }
    val t0 = SystemClock.elapsedRealtime()
    val crop = extractUprightRgb(imageProxy, viewW, viewH, roi, config.maxSourceSide)
      ?: return PaddleScanOutput(emptyList(), 0L, 0L, SystemClock.elapsedRealtime() - t0)
    val rawOut = recognizeRgb(crop.pixels, crop.width, crop.height)

    val sx = (crop.viewRight - crop.viewLeft) / crop.width.toFloat()
    val sy = (crop.viewBottom - crop.viewTop) / crop.height.toFloat()
    val mappedLines = rawOut.lines.map { line ->
      line.copy(
        box = RectF(
          crop.viewLeft + line.box.left * sx,
          crop.viewTop + line.box.top * sy,
          crop.viewLeft + line.box.right * sx,
          crop.viewTop + line.box.bottom * sy,
        )
      )
    }
    return rawOut.copy(lines = mappedLines, totalMs = SystemClock.elapsedRealtime() - t0)
  }

  /** Still-photo path: runs det + rec and scales boxes back to [bitmap]'s own pixel dimensions. */
  fun recognizeBitmap(
    bitmap: Bitmap,
    roi: PaddleRoi? = null,
  ): PaddleScanOutput {
    val t0 = SystemClock.elapsedRealtime()
    val bw = bitmap.width
    val bh = bitmap.height

    val cropX: Int
    val cropY: Int
    val targetBitmap: Bitmap

    if (roi != null && roi.right > roi.left && roi.bottom > roi.top) {
      val x0 = (roi.left).toInt().coerceIn(0, bw - 1)
      val y0 = (roi.top).toInt().coerceIn(0, bh - 1)
      val x1 = (roi.right).toInt().coerceIn(x0 + 1, bw)
      val y1 = (roi.bottom).toInt().coerceIn(y0 + 1, bh)
      cropX = x0
      cropY = y0
      targetBitmap = Bitmap.createBitmap(bitmap, x0, y0, x1 - x0, y1 - y0)
    } else {
      cropX = 0
      cropY = 0
      targetBitmap = bitmap
    }

    val tbw = targetBitmap.width
    val tbh = targetBitmap.height
    val down = min(1f, config.maxSourceSide.toFloat() / max(tbw, tbh))
    val target = if (down < 1f) {
      Bitmap.createScaledBitmap(
        targetBitmap,
        max(16, (tbw * down).roundToInt()),
        max(16, (tbh * down).roundToInt()),
        true,
      )
    } else targetBitmap

    val tw = target.width
    val th = target.height
    val pixels = IntArray(tw * th)
    target.getPixels(pixels, 0, tw, 0, 0, tw, th)
    val res = recognizeRgb(pixels, tw, th)

    if (target !== targetBitmap) target.recycle()
    if (targetBitmap !== bitmap) targetBitmap.recycle()

    val sx = tbw.toFloat() / tw
    val sy = tbh.toFloat() / th
    val mappedLines = res.lines.map { line ->
      line.copy(
        box = RectF(
          cropX + line.box.left * sx,
          cropY + line.box.top * sy,
          cropX + line.box.right * sx,
          cropY + line.box.bottom * sy,
        )
      )
    }
    return res.copy(lines = mappedLines, totalMs = SystemClock.elapsedRealtime() - t0)
  }

  private fun recognizeRgb(srcPixels: IntArray, srcW: Int, srcH: Int): PaddleScanOutput {
    val tDetStart = SystemClock.elapsedRealtime()
    val boxes = runDetection(srcPixels, srcW, srcH)
    val detMs = SystemClock.elapsedRealtime() - tDetStart
    if (boxes.isEmpty()) return PaddleScanOutput(emptyList(), detMs, 0L, detMs)

    val tRecStart = SystemClock.elapsedRealtime()
    val lines = ArrayList<PaddleLine>(boxes.size)
    for (box in boxes) {
      val line = runRecognitionOnBox(srcPixels, srcW, srcH, box) ?: continue
      lines += line
    }
    val recMs = SystemClock.elapsedRealtime() - tRecStart
    return PaddleScanOutput(lines, detMs, recMs, detMs + recMs)
  }

  private fun runDetection(srcPixels: IntArray, srcW: Int, srcH: Int): List<RectF> {
    val scale = min(1f, config.maxDetSide.toFloat() / max(srcW, srcH))
    val validW = max(8, (srcW * scale).roundToInt())
    val validH = max(8, (srcH * scale).roundToInt())
    val padW = max(32, ((validW + 31) / 32) * 32)
    val padH = max(32, ((validH + 31) / 32) * 32)

    val resized = resizeRgb(srcPixels, srcW, srcH, validW, validH)
    val chw = FloatArray(3 * padH * padW)
    val plane = padH * padW
    val mean = config.detMean
    val std = config.detStd

    for (y in 0 until validH) {
      for (x in 0 until validW) {
        val argb = resized[y * validW + x]
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val c0 = if (config.detIsBgr) b else r
        val c2 = if (config.detIsBgr) r else b
        val outIdx = y * padW + x
        chw[outIdx] = (c0 - mean[0]) / std[0]
        chw[plane + outIdx] = (g - mean[1]) / std[1]
        chw[2 * plane + outIdx] = (c2 - mean[2]) / std[2]
      }
    }

    val shape = longArrayOf(1L, 3L, padH.toLong(), padW.toLong())
    return OnnxTensor.createTensor(env, FloatBuffer.wrap(chw), shape).use { inputTensor ->
      detSession.run(mapOf(detInputName to inputTensor)).use { result ->
        val outTensor = result[0] as OnnxTensor
        val outShape = outTensor.info.shape
        val outH = outShape[outShape.size - 2].toInt()
        val outW = outShape[outShape.size - 1].toInt()
        val fb = outTensor.floatBuffer
        val probMap = FloatArray(min(fb.remaining(), outW * outH))
        fb.get(probMap)
        val outValidW = (validW * (outW.toFloat() / padW)).roundToInt().coerceIn(1, outW)
        val outValidH = (validH * (outH.toFloat() / padH)).roundToInt().coerceIn(1, outH)
        dbPost.extractBoxes(probMap, outW, outH, outValidW, outValidH, srcW, srcH)
      }
    }
  }

  private fun runRecognitionOnBox(
    srcPixels: IntArray,
    srcW: Int,
    srcH: Int,
    box: RectF,
  ): PaddleLine? {
    val x0 = floor(box.left).toInt().coerceIn(0, srcW - 1)
    val y0 = floor(box.top).toInt().coerceIn(0, srcH - 1)
    val x1 = ceil(box.right).toInt().coerceIn(x0 + 1, srcW)
    val y1 = ceil(box.bottom).toInt().coerceIn(y0 + 1, srcH)
    val cw = x1 - x0
    val ch = y1 - y0
    if (cw < 4 || ch < 4) return null

    val crop = IntArray(cw * ch)
    for (row in 0 until ch) {
      System.arraycopy(srcPixels, (y0 + row) * srcW + x0, crop, row * cw, cw)
    }

    val recH = config.recHeight
    val scaledW = max(8, (cw * (recH.toFloat() / ch)).roundToInt()).coerceAtMost(config.recMaxWidth)
    val mult = config.recWidthMultiple
    val padW = if (config.useFixedRecWidth) config.recMaxWidth else max(mult, ((scaledW + mult - 1) / mult) * mult)

    val resized = resizeRgb(crop, cw, ch, scaledW, recH)
    val chw = FloatArray(3 * recH * padW) // zero-padded right side (mid-gray when mean=std=0.5)
    val plane = recH * padW
    val mean = config.recMean
    val std = config.recStd

    for (y in 0 until recH) {
      for (x in 0 until scaledW) {
        val argb = resized[y * scaledW + x]
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val c0 = if (config.recIsBgr) b else r
        val c2 = if (config.recIsBgr) r else b
        val outIdx = y * padW + x
        chw[outIdx] = (c0 - mean[0]) / std[0]
        chw[plane + outIdx] = (g - mean[1]) / std[1]
        chw[2 * plane + outIdx] = (c2 - mean[2]) / std[2]
      }
    }

    val shape = longArrayOf(1L, 3L, recH.toLong(), padW.toLong())
    return OnnxTensor.createTensor(env, FloatBuffer.wrap(chw), shape).use { inputTensor ->
      recSession.run(mapOf(recInputName to inputTensor)).use { result ->
        val outTensor = result[0] as OnnxTensor
        val outShape = outTensor.info.shape
        require(outShape.size == 3 && outShape[0] == 1L) {
          "Unexpected rec output shape: ${outShape.contentToString()}"
        }
        val timeSteps = outShape[1].toInt()
        val numClasses = outShape[2].toInt()
        dict.ensureSpaceClassIfNeeded(numClasses)
        require(numClasses == dict.size) {
          "Dictionary size (${dict.size} incl. blank) != rec classes ($numClasses). Check ppocrv6_dict.txt."
        }

        val fb = outTensor.floatBuffer
        val flat = FloatArray(fb.remaining())
        fb.get(flat)

        // Single ONNX forward pass: decode AUTO first, then re-decode the saved matrix if clearly numeric/text.
        val auto = decoder.decode(flat, timeSteps, numClasses, DecodeMode.AUTO)
        if (auto.text.isBlank()) return null

        val digits = auto.text.count { it in '0'..'9' }
        val letters = auto.text.count { it in 'A'..'Z' || it in 'a'..'z' }
        val hasSeparators = auto.text.any { it == '/' || it == ',' || it == '₦' || it == '$' || it == '€' || it == '£' }
        val hasAlphaWord = auto.text.split(' ').any { part ->
          part.length >= 3 && part.all { ch -> ch in 'A'..'Z' || ch in 'a'..'z' }
        }

        var mode = DecodeMode.AUTO
        var chosen = auto

        if (!hasSeparators && !hasAlphaWord && (digits >= 3 || digits + letters >= 6)) {
          val d = decoder.decode(flat, timeSteps, numClasses, DecodeMode.DIGITS_ONLY)
          val dDigits = d.text.count { it in '0'..'9' }
          if (d.text.isNotBlank() && (dDigits >= 8 || dDigits > digits)) {
            mode = DecodeMode.DIGITS_ONLY
            chosen = d
          }
        } else if (!hasSeparators && digits >= 6) {
          val d = decoder.decode(flat, timeSteps, numClasses, DecodeMode.DIGITS_ONLY)
          val dDigits = d.text.count { it in '0'..'9' }
          if (d.text.isNotBlank() && dDigits >= 8) {
            mode = DecodeMode.DIGITS_ONLY
            chosen = d
          }
        }

        if (mode == DecodeMode.AUTO && shouldDecodeLettersOnly(auto.text)) {
          val t = decoder.decode(flat, timeSteps, numClasses, DecodeMode.LETTERS_ONLY, foldCase = true)
          if (t.text.isNotBlank()) {
            mode = DecodeMode.LETTERS_ONLY
            chosen = t
          }
        }

        PaddleLine(
          rawText = auto.text,
          text = chosen.text,
          box = box,
          meanConfidence = chosen.meanConfidence,
          decodedMode = mode,
        )
      }
    }
  }

  private fun shouldDecodeLettersOnly(text: String): Boolean {
    val digits = text.count { it in '0'..'9' }
    val letters = text.count { it in 'A'..'Z' || it in 'a'..'z' }
    return letters >= 3 && digits <= 1
  }

  private class RgbImage(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
    val viewLeft: Float,
    val viewTop: Float,
    val viewRight: Float,
    val viewBottom: Float,
  )

  private fun extractUprightRgb(
    proxy: ImageProxy,
    viewW: Int,
    viewH: Int,
    roi: PaddleRoi,
    maxSide: Int,
  ): RgbImage? {
    val sensorW = proxy.width
    val sensorH = proxy.height
    val rot = ((proxy.imageInfo.rotationDegrees % 360) + 360) % 360
    val upW = if (rot % 180 == 0) sensorW else sensorH
    val upH = if (rot % 180 == 0) sensorH else sensorW

    val scale = max(viewW / upW.toFloat(), viewH / upH.toFloat())
    val dx = (viewW - upW * scale) / 2f
    val dy = (viewH - upH * scale) / 2f
    val u0 = ((roi.left - dx) / scale).coerceIn(0f, upW.toFloat())
    val u1 = ((roi.right - dx) / scale).coerceIn(0f, upW.toFloat())
    val v0 = ((roi.top - dy) / scale).coerceIn(0f, upH.toFloat())
    val v1 = ((roi.bottom - dy) / scale).coerceIn(0f, upH.toFloat())
    if (u1 - u0 < 16f || v1 - v0 < 16f) return null

    val rawW = (u1 - u0).roundToInt().coerceAtLeast(16)
    val rawH = (v1 - v0).roundToInt().coerceAtLeast(16)
    val down = min(1f, maxSide.toFloat() / max(rawW, rawH))
    val dstW = max(16, (rawW * down).roundToInt())
    val dstH = max(16, (rawH * down).roundToInt())

    val yPlane = proxy.planes[0]
    val uPlane = proxy.planes[1]
    val vPlane = proxy.planes[2]
    val yBuf = yPlane.buffer
    val uBuf = uPlane.buffer
    val vBuf = vPlane.buffer
    val yRow = yPlane.rowStride
    val yPix = yPlane.pixelStride
    val uRow = uPlane.rowStride
    val uPix = uPlane.pixelStride
    val vRow = vPlane.rowStride
    val vPix = vPlane.pixelStride
    val uvMaxW = max(0, (sensorW + 1) / 2 - 1)
    val uvMaxH = max(0, (sensorH + 1) / 2 - 1)

    val out = IntArray(dstW * dstH)
    for (j in 0 until dstH) {
      val uy = v0 + (j + 0.5f) * (v1 - v0) / dstH - 0.5f
      for (i in 0 until dstW) {
        val ux = u0 + (i + 0.5f) * (u1 - u0) / dstW - 0.5f
        val fx: Float
        val fy: Float
        when (rot) {
          90 -> { fx = uy; fy = sensorH - 1 - ux }
          180 -> { fx = sensorW - 1 - ux; fy = sensorH - 1 - uy }
          270 -> { fx = sensorW - 1 - uy; fy = ux }
          else -> { fx = ux; fy = uy }
        }
        val sx = fx.roundToInt().coerceIn(0, sensorW - 1)
        val sy = fy.roundToInt().coerceIn(0, sensorH - 1)
        val uvX = (sx / 2).coerceIn(0, uvMaxW)
        val uvY = (sy / 2).coerceIn(0, uvMaxH)

        val yIdx = (sy * yRow + sx * yPix).coerceIn(0, yBuf.limit() - 1)
        val uIdx = (uvY * uRow + uvX * uPix).coerceIn(0, uBuf.limit() - 1)
        val vIdx = (uvY * vRow + uvX * vPix).coerceIn(0, vBuf.limit() - 1)

        val yVal = yBuf.get(yIdx).toInt() and 0xFF
        val uVal = (uBuf.get(uIdx).toInt() and 0xFF) - 128
        val vVal = (vBuf.get(vIdx).toInt() and 0xFF) - 128

        val r = (yVal + 1.402f * vVal).roundToInt().coerceIn(0, 255)
        val g = (yVal - 0.344136f * uVal - 0.714136f * vVal).roundToInt().coerceIn(0, 255)
        val b = (yVal + 1.772f * uVal).roundToInt().coerceIn(0, 255)
        out[j * dstW + i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
      }
    }
    return RgbImage(
      dstW, dstH, out,
      viewLeft = u0 * scale + dx,
      viewTop = v0 * scale + dy,
      viewRight = u1 * scale + dx,
      viewBottom = v1 * scale + dy,
    )
  }

  /** Area-averaging when downscaling (preserves thin pen strokes), bilinear when upscaling. */
  private fun resizeRgb(src: IntArray, sw: Int, sh: Int, dw: Int, dh: Int): IntArray {
    if (sw == dw && sh == dh) return src
    val out = IntArray(dw * dh)
    val rx = sw.toFloat() / dw
    val ry = sh.toFloat() / dh
    if (dw < sw || dh < sh) {
      for (ty in 0 until dh) {
        val y0 = ty * ry
        val y1 = (ty + 1) * ry
        val iy0 = floor(y0).toInt().coerceIn(0, sh - 1)
        val iy1 = min(sh, ceil(y1).toInt())
        for (tx in 0 until dw) {
          val x0 = tx * rx
          val x1 = (tx + 1) * rx
          val ix0 = floor(x0).toInt().coerceIn(0, sw - 1)
          val ix1 = min(sw, ceil(x1).toInt())
          var sr = 0f; var sg = 0f; var sb = 0f; var wSum = 0f
          for (iy in iy0 until iy1) {
            val wy = min(iy + 1f, y1) - max(iy.toFloat(), y0)
            val row = iy * sw
            for (ix in ix0 until ix1) {
              val wx = min(ix + 1f, x1) - max(ix.toFloat(), x0)
              val w = wx * wy
              val p = src[row + ix]
              sr += ((p ushr 16) and 0xFF) * w
              sg += ((p ushr 8) and 0xFF) * w
              sb += (p and 0xFF) * w
              wSum += w
            }
          }
          val inv = if (wSum > 0f) 1f / wSum else 0f
          val r = (sr * inv).roundToInt().coerceIn(0, 255)
          val g = (sg * inv).roundToInt().coerceIn(0, 255)
          val b = (sb * inv).roundToInt().coerceIn(0, 255)
          out[ty * dw + tx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
      }
    } else {
      for (ty in 0 until dh) {
        val fy = ((ty + 0.5f) * ry - 0.5f).coerceIn(0f, (sh - 1).toFloat())
        val y0 = fy.toInt()
        val y1 = min(y0 + 1, sh - 1)
        val wy = fy - y0
        for (tx in 0 until dw) {
          val fx = ((tx + 0.5f) * rx - 0.5f).coerceIn(0f, (sw - 1).toFloat())
          val x0 = fx.toInt()
          val x1 = min(x0 + 1, sw - 1)
          val wx = fx - x0
          val p00 = src[y0 * sw + x0]
          val p10 = src[y0 * sw + x1]
          val p01 = src[y1 * sw + x0]
          val p11 = src[y1 * sw + x1]
          fun interp(shift: Int): Int {
            val c00 = (p00 ushr shift) and 0xFF
            val c10 = (p10 ushr shift) and 0xFF
            val c01 = (p01 ushr shift) and 0xFF
            val c11 = (p11 ushr shift) and 0xFF
            val top = c00 * (1f - wx) + c10 * wx
            val bot = c01 * (1f - wx) + c11 * wx
            return (top * (1f - wy) + bot * wy).roundToInt().coerceIn(0, 255)
          }
          out[ty * dw + tx] = (0xFF shl 24) or (interp(16) shl 16) or (interp(8) shl 8) or interp(0)
        }
      }
    }
    return out
  }

  override fun close() {
    detSession.close()
    recSession.close()
    // Leave shared OrtEnvironment singleton open so sessions can be recreated on resume.
  }

  companion object {
    private const val TAG = "PaddleOcrEngine"
  }
}

/**
 * Thread-safe wrapper bridging PaddleOCR lines into existing NubanExtractor, NameMatcher, and FrameVoter
 * without editing Nuban.kt or NameMatcher.kt.
 * Uses requiredHigh = 1 so checksum-verified NUBANs confirm on the first clean frame.
 */
class HandwritingNubanFilter(
  window: Int = 4,
  requiredHigh: Int = 1,
  required: Int = 2,
) {
  private val lock = Any()
  private val voter = FrameVoter(window, requiredHigh, required)

  fun filter(lines: List<PaddleLine>): NubanCandidate? {
    val found = extractCandidates(lines)
    return synchronized(lock) { voter.submit(found).firstOrNull() }
  }

  fun pickStill(lines: List<PaddleLine>): NubanCandidate? =
    extractCandidates(lines).minByOrNull { it.confidence.ordinal }

  fun reset() = synchronized(lock) { voter.reset() }

  private fun extractCandidates(lines: List<PaddleLine>): List<NubanCandidate> {
    if (lines.isEmpty()) return emptyList()
    val rawLines = lines.map { it.text }
    val enriched = enrichWithFuzzyName(rawLines)
    val candidates = NubanExtractor.extractFromLines(enriched).map { it.candidate }
    if (candidates.isNotEmpty()) return candidates

    // Fallback: check rawText lines in case AUTO mode result provides matching context
    val unchosenLines = lines.map { it.rawText }
    val enrichedUnchosen = enrichWithFuzzyName(unchosenLines)
    return NubanExtractor.extractFromLines(enrichedUnchosen).map { it.candidate }
  }

  /**
   * If exact BankDirectory/FintechDirectory matching misses a slightly misspelled handwritten bank name
   * (e.g. "ZENlTH BANK", "FRST BANK"), appends the unique best NameMatcher hit as context for NubanExtractor.
   */
  private fun enrichWithFuzzyName(lines: List<String>): List<String> {
    val joined = lines.joinToString("\n")
    if (BankDirectory.findIn(joined) != null || FintechDirectory.findIn(joined) != null) {
      return lines
    }
    var best: NameMatch? = null
    var tie = false
    for (line in lines) {
      val m = NameMatcher.match(line)
      if (m.bank == null && m.fintech == null) continue
      val prev = best
      if (prev == null || m.distance < prev.distance) {
        best = m
        tie = false
      } else if (m.distance == prev.distance &&
        (m.bank?.code != prev.bank?.code || m.fintech?.name != prev.fintech?.name)
      ) {
        tie = true
      }
    }
    if (best == null || tie) return lines
    val canonical = best.bank?.name ?: best.fintech?.name ?: return lines
    return lines + canonical
  }
}
