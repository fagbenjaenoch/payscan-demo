package com.fagbenjaenoch.payscandemo

import kotlin.math.max

/**
 * Anything that turns 32x32 crops into 37 probabilities each:
 * digits 0-9 (indexes 0..9), block letters A-Z (10..35), then "not a character" (36).
 */
interface DigitModel {
  /** Each crop is a FloatArray(1024), values 0..1, ink = 1. Returns one FloatArray(37) per crop. */
  fun predict(crops: List<FloatArray>): List<FloatArray>
}

/** Positions inside the model's 37 outputs. */
object CharClasses {
  const val COUNT = 37
  const val LETTER_BASE = 10
  const val JUNK = 36
}

/** What the user picked in the UI (bank or fintech chip). Both null = not told. */
data class HandwritingContext(val bank: Bank? = null, val fintech: Fintech? = null)

enum class ReadStatus { OK, NO_TEXT, NO_NUMBER, NOT_DIGITS, BAD_PREFIX }

class HandwritingResult(
  val status: ReadStatus,
  val candidate: NubanCandidate?,
  /** The bank / fintech name that was read from the handwriting (fuzzy matched), if any. */
  val name: NameMatch? = null,
  /** Debug text: what each line was read as, plus timings. */
  val note: String? = null,
)

/**
 * Reads the writing zone: any number of lines, in any order (bank name, account name, account number,
 * or "BANK 0123456789" on one line). Call [read] once per camera frame from ONE thread (the analyzer thread).
 *
 *   zone strip -> [LineSplitter] lines -> [DigitSegmenter] characters (one model batch for everything)
 *   -> every character is a digit or a letter -> longest run of 10..11 digits = the number
 *   -> the letters of each line are fuzzy matched to a bank/fintech ([NameMatcher])
 *   -> [HandwritingInterpreter] checks the number against that bank (checksum, one-digit fixes).
 *
 * Number probabilities are averaged over the last few frames, bank names are voted over the last few frames.
 */
class HandwritingReader(
  private val model: DigitModel,
  private val averageFrames: Int = 4,
  private val nameFrames: Int = 5,
  private val maxCrops: Int = 70,
) {
  private val history = ArrayDeque<List<FloatArray>>()
  private val names = ArrayDeque<NameMatch?>()

  @Synchronized
  fun reset() { history.clear(); names.clear() }

  /** One segmented character: its box and the model's 37 probabilities. */
  private class Ch(val left: Int, val probs: FloatArray) {
    val digit get() = digitMass(probs)
    val letter get() = letterMass(probs)
    val junk get() = probs[CharClasses.JUNK]
    var isDigit = false
  }

  private class Line(val chars: List<Ch>)

  /** Live path: one picture of the whole zone; the lines are found here. */
  @Synchronized
  fun read(strip: GrayStrip, ctx: HandwritingContext = HandwritingContext()): HandwritingResult {
    val t0 = System.nanoTime()
    val bands = LineSplitter.bands(strip)
    return readLines(bands.map { LineSplitter.cut(strip, it) }, ctx, t0)
  }

  /**
   * Core: one picture per text line, top to bottom. The still-photo path ([StillReader]) calls this directly
   * with lines cut from the full-resolution photo.
   */
  @Synchronized
  fun readLines(strips: List<GrayStrip>, ctx: HandwritingContext = HandwritingContext(), startedAt: Long = System.nanoTime()): HandwritingResult {
    val t0 = startedAt
    if (strips.isEmpty()) { history.clear(); return HandwritingResult(ReadStatus.NO_TEXT, null, note = "no lines") }

    // 1. Characters of every line, classified in one batch.
    val segs = strips.map { DigitSegmenter.segment(it, null) }
    val lines = classifyLines(segs.map { s -> s.crops to s.boxes.map { it.left } })

    // 2. Lines whose digit count is close to a number but not exactly 10/11: segment again knowing the count.
    var again = false
    val fixed = lines.mapIndexed { i, line ->
      val leaning = line.chars.count { it.digit >= it.letter }
      if (numberWindow(line) == null && line.chars.size in 8..13 && line.chars.size !in 10..11 && leaning >= 6) {
        val re = DigitSegmenter.segment(strips[i], 10..11)
        if (re.crops.size in 10..11) { again = true; re } else null
      } else null
    }
    val finalLines = if (!again) lines else {
      val redo = classifyLines(fixed.map { s -> if (s == null) emptyList<FloatArray>() to emptyList() else s.crops to s.boxes.map { it.left } })
      lines.mapIndexed { i, l -> if (fixed[i] != null) redo[i] else l }
    }
    val t1 = System.nanoTime()

    // 3. The number windows: 10..11 digit-like characters in a line. A line can hold at most one.
    val windows = ArrayList<List<Ch>>()
    for (line in finalLines) {
      val w = numberWindow(line) ?: continue
      windows += w
      for (c in line.chars) c.isDigit = c in w     // the rest of this line is text (a bank name written before it)
    }

    // 4. The bank: letters of each line, fuzzy matched. The best (fewest mistakes, longest alias) wins.
    var found: NameMatch? = null
    val texts = ArrayList<String>()
    for (line in finalLines) {
      val letters = line.chars.filter { !it.isDigit && it.junk < 0.5f }
        .map { c -> ('A' + (CharClasses.LETTER_BASE until CharClasses.LETTER_BASE + 26).maxByOrNull { c.probs[it] }!! - CharClasses.LETTER_BASE) }
        .joinToString("")
      texts += letters
      val m = NameMatcher.match(letters)
      if ((m.bank != null || m.fintech != null) && (found == null || m.distance < found.distance)) found = m
    }
    names.addLast(found)
    while (names.size > nameFrames) names.removeFirst()
    val voted = names.filterNotNull().groupBy { it.bank?.code ?: it.fintech?.name }
      .maxByOrNull { it.value.size }?.takeIf { it.value.size >= 2 || names.size == 1 }?.value?.last()

    val note = "lines ${finalLines.size} chars ${finalLines.sumOf { it.chars.size }} text=${texts.joinToString("|")} " +
      "read ${((t1 - t0) / 1_000_000)}ms"
    if (windows.isEmpty()) { history.clear(); return HandwritingResult(ReadStatus.NO_NUMBER, null, voted, note) }

    // With several number-like lines (a page with dates, amounts, phone numbers) the one that passes the bank
    // checksum wins, then the more confident reading. With one line there is nothing to decide.
    val context = HandwritingContext(bank = ctx.bank ?: voted?.bank, fintech = ctx.fintech ?: voted?.fintech)
    val best = if (windows.size == 1) windows[0]
    else windows.maxWithOrNull(compareBy<List<Ch>>({ rankScore(it, context) }, { digitConfidence(it) }))!!

    // 5. Average over frames while the number keeps the same length, decode on the digit slice.
    val probs = best.map { it.probs }
    if (history.isNotEmpty() && history.last().size != probs.size) history.clear()
    history.addLast(probs)
    while (history.size > averageFrames) history.removeFirst()
    val avg = List(probs.size) { i -> FloatArray(CharClasses.COUNT) { c -> history.map { it[i][c] }.average().toFloat() } }
    if (avg.any { it[CharClasses.JUNK] > 0.5f }) return HandwritingResult(ReadStatus.NOT_DIGITS, null, voted, note)

    val digits = toDigits(avg) ?: return HandwritingResult(ReadStatus.BAD_PREFIX, null, voted, note)
    return HandwritingResult(ReadStatus.OK, HandwritingInterpreter.interpret(digits, context), voted, note)
  }

  /** Renormalises over the 10 digit classes; an 11-character number must start with a written 0, which is dropped. */
  private fun toDigits(probs: List<FloatArray>): List<FloatArray>? {
    val digits = probs.map { p ->
      val s = max(1e-6f, p.take(10).sum())
      FloatArray(10) { p[it] / s }
    }
    if (digits.size != 11) return digits
    if (digits[0].indices.maxByOrNull { digits[0][it] } != 0) return null
    return digits.drop(1)
  }

  /** How good a number line looks for ranking: HIGH 3, MEDIUM 2, LOW 1, unreadable 0. */
  private fun rankScore(window: List<Ch>, ctx: HandwritingContext): Int {
    val digits = toDigits(window.map { it.probs }) ?: return 0
    return when (HandwritingInterpreter.interpret(digits, ctx).confidence) {
      Confidence.HIGH -> 3
      Confidence.MEDIUM -> 2
      Confidence.LOW -> 1
    }
  }

  /** Runs every crop of every line through the model in ONE call and labels each character digit or letter. */
  private fun classifyLines(input: List<Pair<List<FloatArray>, List<Int>>>): List<Line> {
    val all = ArrayList<FloatArray>()
    for ((crops, _) in input) for (c in crops) if (all.size < maxCrops) all += c
    val probs = if (all.isEmpty()) emptyList() else model.predict(all)
    var k = 0
    return input.map { (crops, lefts) ->
      val chars = ArrayList<Ch>()
      for (i in crops.indices) { if (k >= probs.size) break; chars += Ch(lefts[i], probs[k++]) }
      // Junk (a smudge, a ruled line fragment) is not a character: leave it out.
      val kept = chars.filter { it.junk < 0.5f }
      for (c in kept) c.isDigit = c.digit >= c.letter
      // Settle lone lookalikes using the neighbours: an O between digits is a 0, a 0 between letters is an O.
      for (i in 1 until kept.size - 1) {
        val a = kept[i - 1]; val b = kept[i]; val n = kept[i + 1]
        if (a.isDigit && n.isDigit && !b.isDigit && b.digit >= 0.2f) b.isDigit = true
        else if (!a.isDigit && !n.isDigit && b.isDigit && b.letter >= 0.2f) b.isDigit = false
      }
      Line(kept)
    }
  }

  /**
   * The 10 or 11 consecutive characters of a line that most look like an account number, or null.
   * A digit and a letter can look the same (1/I, 0/O, 5/S, 8/B), so single characters are never decisive:
   * the window counts as a number when most of its characters lean digit. For a line of exactly 10 or 11
   * characters that is the whole line; for "GTB 0123456789" it is the part on the right.
   */
  private fun numberWindow(line: Line): List<Ch>? {
    val cs = line.chars
    var best: List<Ch>? = null
    var bestScore = -1.0
    for (len in intArrayOf(10, 11)) {
      if (cs.size < len) continue
      for (s in 0..cs.size - len) {
        val w = cs.subList(s, s + len)
        val lean = w.count { it.digit >= it.letter }.toDouble() / len
        if (lean < 0.6) continue
        var score = digitConfidence(w)
        // Eleven characters only when the first one really is a written 0 (phone style).
        if (len == 11) score = if (w[0].probs.indices.maxByOrNull { w[0].probs[it] } == 0) score + 0.05 else score - 0.5
        if (score > bestScore) { bestScore = score; best = w }
      }
    }
    return best
  }

  private fun digitConfidence(run: List<Ch>) = run.sumOf { digitMass(it.probs).toDouble() } / run.size

  private companion object {
    fun digitMass(p: FloatArray): Float { var s = 0f; for (i in 0..9) s += p[i]; return s }
    fun letterMass(p: FloatArray): Float { var s = 0f; for (i in 10..35) s += p[i]; return s }
  }
}

/** Turns 10 per-digit probability vectors into a [NubanCandidate] using the NUBAN / phone-number rules. */
object HandwritingInterpreter {
  private const val SURE = 0.6f          // every digit at least this confident -> "consistent" stays HIGH/MEDIUM
  private const val MIN_ALT = 0.10f      // a runner-up digit must have at least this probability to be tried
  private const val WEAK_POSITIONS = 3   // only the least-sure digits are ever changed

  fun interpret(digitProbs: List<FloatArray>, ctx: HandwritingContext): NubanCandidate {
    require(digitProbs.size == 10) { "expected 10 digits" }
    val best = CharArray(10) { i -> ('0'.code + digitProbs[i].indices.maxByOrNull { digitProbs[i][it] }!!).toChar() }
    val number = String(best)
    val bestProbs = List(10) { i -> digitProbs[i].max() }
    val minP = bestProbs.min()

    val bank = ctx.bank
    val wallet = bank == null && (ctx.fintech != null || WalletNumber.isPhoneShaped(number))
    val isValid: (String) -> Boolean = when {
      bank != null -> { s -> NubanValidator.isValid(bank.code, s) }
      wallet -> { s -> WalletNumber.isPhoneShaped(s) }
      else -> { _ -> false }          // unknown bank: nothing to check against
    }

    val kind = if (wallet) Kind.WALLET else Kind.BANK_NUBAN
    if (bank == null && !wallet) {
      return NubanCandidate(number, kind, Confidence.LOW, digitProbs = bestProbs)
    }
    if (isValid(number)) {
      val c = when {
        minP < SURE -> if (wallet) Confidence.LOW else Confidence.MEDIUM
        // No checksum exists for wallets, so never HIGH; MEDIUM only if the user named the fintech.
        wallet -> if (ctx.fintech != null) Confidence.MEDIUM else Confidence.LOW
        else -> Confidence.HIGH
      }
      return NubanCandidate(number, kind, c, bank = bank, fintech = ctx.fintech, digitProbs = bestProbs)
    }
    return NubanCandidate(
      number, kind, Confidence.LOW, bank = bank, fintech = ctx.fintech,
      suggestedFix = suggestFix(best, digitProbs, isValid), digitProbs = bestProbs,
    )
  }

  private class Fix(val number: String, val score: Double)

  /**
   * Tries swapping the 1-2 least-sure digits for their runner-up and keeps swaps that pass [isValid].
   * A number is returned only if one swap clearly beats the others (about 1 random swap in 10 passes
   * a checksum by luck, so a lone weak "winner" is not trusted).
   */
  fun suggestFix(best: CharArray, probs: List<FloatArray>, isValid: (String) -> Boolean): String? {
    val weak = probs.indices.sortedBy { probs[it].max() }.take(WEAK_POSITIONS)
    val alts = weak.associateWith { i ->
      probs[i].indices.filter { it != best[i] - '0' && probs[i][it] >= MIN_ALT }
        .sortedByDescending { probs[i][it] }.take(2)
    }
    fun ratio(i: Int, d: Int) = probs[i][d].toDouble() / probs[i][best[i] - '0'].coerceAtLeast(1e-6f)

    val fixes = ArrayList<Fix>()
    for (a in weak) for (da in alts[a].orEmpty()) {
      val one = best.copyOf().also { it[a] = ('0'.code + da).toChar() }
      if (isValid(String(one))) fixes += Fix(String(one), ratio(a, da))
      for (b in weak) {
        if (b <= a) continue
        for (db in alts[b].orEmpty()) {
          val two = one.copyOf().also { it[b] = ('0'.code + db).toChar() }
          if (isValid(String(two))) fixes += Fix(String(two), ratio(a, da) * ratio(b, db))
        }
      }
    }
    fixes.sortByDescending { it.score }
    val top = fixes.firstOrNull() ?: return null
    return if (fixes.size == 1 || top.score >= 3 * fixes[1].score) top.number else null
  }
}
