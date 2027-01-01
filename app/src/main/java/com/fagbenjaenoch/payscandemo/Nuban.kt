package com.fagbenjaenoch.payscandemo

/*
 * Fully offline account-number filter for ML Kit / PaddleOCR output. No Android or ML Kit
 * dependencies, so it can be unit-tested on the JVM.
 *
 * Finds two kinds of numbers:
 *   - BANK_NUBAN: 10-digit commercial bank / OFI numbers, verified with the NUBAN checksum
 *   - WALLET:     fintech numbers = Nigerian mobile number minus the leading 0 (no checksum exists)
 */

enum class Confidence { HIGH, MEDIUM, LOW }

enum class Kind { BANK_NUBAN, WALLET }

data class Bank(val code: String, val name: String, val aliases: List<String>)

data class Fintech(val name: String, val aliases: List<String>)

data class NubanCandidate(
  val number: String,
  val kind: Kind,
  val confidence: Confidence,
  val bank: Bank? = null,
  val fintech: Fintech? = null,
  val suggestedFix: String? = null,
  /** Handwriting only: optional per-digit confidence (0..1) for highlighting weak digits. */
  val digitProbs: List<Float>? = null,
)

/** Pure-Kotlin bounding box (any consistent coordinate space, e.g. image or PreviewView pixels). */
data class LineBounds(
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
) {
  val width: Float get() = (right - left).coerceAtLeast(0f)
  val height: Float get() = (bottom - top).coerceAtLeast(0f)
  val centerX: Float get() = (left + right) / 2f
  val centerY: Float get() = (top + bottom) / 2f
}

/** One OCR line with optional bounding box for spatial bank-to-account pairing. */
data class PositionedLine(
  val text: String,
  val bounds: LineBounds? = null,
)

/** A candidate plus the index of the OCR line it was found on (so the UI can link/highlight boxes). */
data class LineMatch(val candidate: NubanCandidate, val lineIndex: Int)

/** Matches whole-word aliases; returns an item only if exactly one item is mentioned. */
internal class AliasIndex<T : Any>(items: List<T>, aliases: (T) -> List<String>) {
  private val patterns: Map<T, List<Regex>> = items.associateWith { item ->
    aliases(item).map { Regex("\\b${Regex.escape(it)}\\b") }
  }

  fun findIn(text: String): T? {
    val t = text.lowercase()
    return patterns.filter { (_, regexes) -> regexes.any { it.containsMatchIn(t) } }
      .keys.singleOrNull()
  }
}

/**
 * Starter list of CBN/NIBSS bank codes (3-digit DMB codes or 6-digit OFI/PMB codes).
 * Verify every code against the official CBN/NIBSS list and keep it updatable.
 */
object BankDirectory {
  val banks = listOf(
    Bank("044", "Access Bank", listOf("access bank")),
    Bank("023", "Citibank", listOf("citibank")),
    Bank("050", "Ecobank", listOf("ecobank", "ecobank nigeria")),
    Bank("070", "Fidelity Bank", listOf("fidelity bank", "fidelity")),
    Bank("011", "First Bank", listOf("first bank", "firstbank", "fbn")),
    Bank("214", "FCMB", listOf("fcmb", "first city monument", "first city monument bank")),
    Bank("058", "GTBank", listOf("gtb", "gtbank", "guaranty trust", "guaranty trust bank")),
    Bank("030", "Heritage Bank", listOf("heritage bank", "heritage")),
    Bank("082", "Keystone Bank", listOf("keystone bank", "keystone")),
    Bank("076", "Polaris Bank", listOf("polaris bank", "polaris")),
    Bank("101", "Providus Bank", listOf("providus bank", "providus")),
    Bank("221", "Stanbic IBTC", listOf("stanbic ibtc", "stanbic")),
    Bank("068", "Standard Chartered", listOf("standard chartered", "standard chartered bank")),
    Bank("232", "Sterling Bank", listOf("sterling bank", "sterling")),
    Bank("032", "Union Bank", listOf("union bank")),
    Bank("033", "UBA", listOf("uba", "united bank for africa")),
    Bank("215", "Unity Bank", listOf("unity bank")),
    Bank("035", "Wema Bank", listOf("wema bank", "wema")),
    Bank("057", "Zenith Bank", listOf("zenith bank", "zenith")),
    Bank("301", "Jaiz Bank", listOf("jaiz bank", "jaiz")),
    Bank("102", "Titan Trust Bank", listOf("titan trust bank", "titan trust", "titan")),
    Bank("103", "Globus Bank", listOf("globus bank", "globus")),
    Bank("100", "SunTrust Bank", listOf("suntrust bank", "suntrust")),
    Bank("105", "PremiumTrust Bank", listOf("premium trust bank", "premium trust", "premiumtrust")),
    Bank("104", "Parallex Bank", listOf("parallex bank", "parallex")),
    Bank("303", "Lotus Bank", listOf("lotus bank", "lotus")),
    Bank("302", "TAJBank", listOf("taj bank", "tajbank", "taj")),
    Bank("106", "Signature Bank", listOf("signature bank", "signature")),
    Bank("107", "Optimus Bank", listOf("optimus bank", "optimus")),
    Bank("304", "The Alternative Bank", listOf("alternative bank", "the alternative bank")),
    Bank("090267", "Kuda MFB", listOf("kuda bank", "kuda", "kuda mfb")),
    Bank("090115", "Moniepoint MFB", listOf("moniepoint mfb", "moniepoint", "monie point")),
    Bank("090178", "FairMoney MFB", listOf("fairmoney bank", "fairmoney", "fair money", "fairmoney mfb")),
    Bank("566", "VFD MFB", listOf("vfd bank", "vfd", "vfd mfb")),
    Bank("565", "Carbon MFB", listOf("carbon bank", "carbon", "paylater")),
    Bank("120001", "Momo PSB", listOf("momo psb", "momo", "mtn momo")),
    Bank("120003", "SmartCash PSB", listOf("smartcash psb", "smartcash", "smart cash")),
    Bank("120021", "9PSB", listOf("9psb", "9 payment service bank")),
  )

  private val index = AliasIndex(banks) { it.aliases }
  fun findIn(text: String): Bank? = index.findIn(text)
}

/** Fintechs whose account number is the customer's phone number minus the leading 0 or supported digital wallets. */
object FintechDirectory {
  val fintechs = listOf(
    Fintech("OPay", listOf("opay", "paycom")),
    Fintech("PalmPay", listOf("palmpay", "palm pay")),
    Fintech("Moniepoint", listOf("moniepoint", "monie point")),
    Fintech("Kuda", listOf("kuda")),
    Fintech("PiggyVest", listOf("piggyvest", "pocket", "pocketapp")),
    Fintech("Paga", listOf("paga")),
  )

  private val index = AliasIndex(fintechs) { it.aliases }
  fun findIn(text: String): Fintech? = index.findIn(text)
}

object NubanValidator {
  // Repeating 3,7,3 weights for 3-digit DMB + 9-digit serial (12) and 6-digit OFI + 9-digit serial (15).
  private val SEEDS_3 = intArrayOf(3, 7, 3, 3, 7, 3, 3, 7, 3, 3, 7, 3)
  private val SEEDS_6 = intArrayOf(3, 7, 3, 3, 7, 3, 3, 7, 3, 3, 7, 3, 3, 7, 3)

  // Digits OCR commonly mixes up, used for single-digit correction.
  private val LOOKALIKES = mapOf(
    '0' to "68", '1' to "7", '2' to "7", '3' to "8", '4' to "9",
    '5' to "6", '6' to "058", '7' to "12", '8' to "0369", '9' to "48",
  )

  fun checkDigit(bankCode: String, serial9: String): Int {
    val seeds = when (bankCode.length) {
      3 -> SEEDS_3
      6 -> SEEDS_6
      else -> error("Unsupported bank code length: ${bankCode.length}")
    }
    require(serial9.length == 9) { "serial9 must be 9 digits" }
    val digits = bankCode + serial9
    var sum = 0
    for (i in digits.indices) sum += (digits[i] - '0') * seeds[i]
    val r = 10 - (sum % 10)
    return if (r == 10) 0 else r
  }

  fun isValid(bankCode: String, account: String): Boolean =
    (bankCode.length == 3 || bankCode.length == 6) &&
      bankCode.all(Char::isDigit) &&
      account.length == 10 &&
      account.all(Char::isDigit) &&
      checkDigit(bankCode, account.substring(0, 9)) == account[9] - '0'

  /** Banks for which this number is checksum-valid. Weak evidence on its own. */
  fun banksPassing(account: String): List<Bank> =
    BankDirectory.banks.filter { isValid(it.code, account) }

  /** If exactly one lookalike substitution makes the number valid for this bank, return it. */
  fun singleDigitFix(bankCode: String, account: String): String? {
    val fixes = mutableSetOf<String>()
    for (i in account.indices) {
      for (alt in LOOKALIKES[account[i]].orEmpty()) {
        val variant = account.substring(0, i) + alt + account.substring(i + 1)
        if (isValid(bankCode, variant)) fixes += variant
      }
    }
    return fixes.singleOrNull()
  }
}

object WalletNumber {
  private val PREFIX = Regex("^(70|80|81|90|91)\\d{8}$")

  /** Shape check only (about 6% of random 10-digit numbers pass). There is no checksum. */
  fun isPhoneShaped(number: String): Boolean = PREFIX.matches(number)
}

object NubanExtractor {
  private val CONFUSABLE = mapOf(
    'O' to '0', 'o' to '0', 'I' to '1', 'l' to '1', '|' to '1',
    'S' to '5', 's' to '5', 'B' to '8', 'Z' to '2', 'z' to '2',
  )

  private const val C = "[0-9OoIl|SsBZz]"
  private const val MIN_DIGITS = 8

  private const val MAX_ABOVE_GAP_FACTOR = 4.5f
  private const val MAX_BELOW_GAP_FACTOR = 2.5f
  private const val MAX_ABOVE_LINES = 4
  private const val MAX_BELOW_LINES = 2

  private val CANDIDATE =
    Regex("(?<![0-9A-Za-z])$C(?:[ \\-.]?$C){9}(?![0-9A-Za-z])")

  private val PHONE_LONG = Regex(
    "(?<![0-9A-Za-z])(?:\\+?234|[0Oo])[ \\-.]?[789]$C(?:[ \\-.]?$C){8}(?![0-9A-Za-z])"
  )

  private val KEYWORD = Regex("\\b(account|acct|a/c|nuban)\\b", RegexOption.IGNORE_CASE)

  private data class RawHit(
    val lineIndex: Int,
    val number: String,
    val bareForm: Boolean,
    val range: IntRange,
  )

  private data class InstitutionHit(val bank: Bank? = null, val fintech: Fintech? = null) {
    val isEmpty: Boolean get() = bank == null && fintech == null
  }

  private data class Context(val bank: Bank?, val fintech: Fintech?, val hasKeyword: Boolean)

  /** Convenience for tests and single strings. */
  fun extract(frameText: String): List<NubanCandidate> =
    extractFromLines(listOf(frameText)).map { it.candidate }

  /** Backward-compatible text-only entry point (uses line order without coordinates). */
  fun extractFromLines(lines: List<String>): List<LineMatch> =
    extractFromPositionedLines(lines.map { PositionedLine(it) })

  /**
   * Scans one frame with spatial per-account bank/fintech pairing so stacked or multi-column
   * flyers do not bleed bank names across accounts.
   *
   * [hasKeyword] stays document-wide because headers like "Account Name: ..." often apply
   * to every account listed underneath.
   */
  fun extractFromPositionedLines(
    lines: List<PositionedLine>,
    fuzzyBank: ((String) -> Bank?)? = null,
    fuzzyFintech: ((String) -> Fintech?)? = null,
  ): List<LineMatch> {
    if (lines.isEmpty() || lines.sumOf { countDigits(it.text) } < MIN_DIGITS) return emptyList()

    // 1) Collect all valid-shape account hits per line first.
    val hitsByLine = HashMap<Int, List<RawHit>>()
    for (i in lines.indices) {
      val lineText = lines[i].text
      if (countDigits(lineText) < MIN_DIGITS) continue
      val hits = findRawHits(i, lineText)
      if (hits.isNotEmpty()) hitsByLine[i] = hits
    }
    if (hitsByLine.isEmpty()) return emptyList()

    val accountLineIndices = hitsByLine.keys
    val hasKeyword = lines.any { KEYWORD.containsMatchIn(it.text) }

    // Precompute exact/fuzzy bank+fintech matches for non-number header lines.
    val headerMatches = arrayOfNulls<InstitutionHit>(lines.size)
    for (i in lines.indices) {
      if (i in accountLineIndices) continue
      val m = matchInstitution(lines[i].text, fuzzyBank, fuzzyFintech)
      if (!m.isEmpty) headerMatches[i] = m
    }

    // 2) Pair each account hit strictly with its own line or nearest unowned header line.
    val bestByNumber = LinkedHashMap<String, LineMatch>()
    for ((lineIdx, lineHits) in hitsByLine) {
      val lineText = lines[lineIdx].text
      for (pos in lineHits.indices) {
        val hit = lineHits[pos]
        val inst = resolveInstitution(
          lines = lines,
          accountLineIndices = accountLineIndices,
          headerMatches = headerMatches,
          lineIdx = lineIdx,
          lineText = lineText,
          lineHits = lineHits,
          hitPos = pos,
          fuzzyBank = fuzzyBank,
          fuzzyFintech = fuzzyFintech,
        )
        val ctx = Context(bank = inst.bank, fintech = inst.fintech, hasKeyword = hasKeyword)
        val candidate = classify(hit.number, hit.bareForm, ctx) ?: continue
        val prev = bestByNumber[candidate.number]
        if (prev == null || isBetterMatch(candidate, prev.candidate)) {
          bestByNumber[candidate.number] = LineMatch(candidate, lineIdx)
        }
      }
    }

    // 3) Deterministic sort: confidence -> named bank/fintech -> top-to-bottom -> number.
    return bestByNumber.values.sortedWith(
      compareBy<LineMatch>(
        { it.candidate.confidence.ordinal },
        { if (hasInstitution(it.candidate)) 0 else 1 },
        { lines[it.lineIndex].bounds?.top ?: it.lineIndex.toFloat() },
        { it.candidate.number },
      )
    )
  }

  /** True if [blockText], after dropping separators and fixing letter lookalikes, contains [number]. */
  fun containsNumber(blockText: String, number: String): Boolean {
    val cleaned = blockText.filter { it !in " -.+" }.map { CONFUSABLE[it] ?: it }.joinToString("")
    return number in cleaned
  }

  private fun findRawHits(lineIndex: Int, text: String): List<RawHit> {
    val out = ArrayList<RawHit>()
    val longRanges = ArrayList<IntRange>()

    for (m in PHONE_LONG.findAll(text)) {
      longRanges += m.range
      val national = nationalNumber(m.value) ?: continue
      out += RawHit(lineIndex, national, bareForm = false, range = m.range)
    }

    for (m in CANDIDATE.findAll(text)) {
      if (longRanges.any { it.first <= m.range.last && m.range.first <= it.last }) continue
      val number = normalize(m.value) ?: continue
      if (number.length != 10) continue
      if (number.toSet().size <= 2) continue // 0000000000, 1212121212, ...
      out += RawHit(lineIndex, number, bareForm = true, range = m.range)
    }

    return out.sortedBy { it.range.first }
  }

  private fun resolveInstitution(
    lines: List<PositionedLine>,
    accountLineIndices: Set<Int>,
    headerMatches: Array<InstitutionHit?>,
    lineIdx: Int,
    lineText: String,
    lineHits: List<RawHit>,
    hitPos: Int,
    fuzzyBank: ((String) -> Bank?)?,
    fuzzyFintech: ((String) -> Fintech?)?,
  ): InstitutionHit {
    // 2a) Same line first (slices between hits when multiple accounts share one line).
    val sameLine = if (lineHits.size == 1) {
      matchInstitution(lineText, fuzzyBank, fuzzyFintech)
    } else {
      val hit = lineHits[hitPos]
      val prevEnd = if (hitPos == 0) 0 else lineHits[hitPos - 1].range.last + 1
      val before = matchInstitution(lineText.substring(prevEnd, hit.range.last + 1), fuzzyBank, fuzzyFintech)
      if (!before.isEmpty) before else {
        val nextStart = if (hitPos == lineHits.lastIndex) lineText.length else lineHits[hitPos + 1].range.first
        matchInstitution(lineText.substring(hit.range.first, nextStart), fuzzyBank, fuzzyFintech)
      }
    }
    if (!sameLine.isEmpty) return sameLine

    // 2b) Nearest aligned header line ABOVE (primary flyer/receipt convention).
    findHeaderAbove(lines, accountLineIndices, headerMatches, lineIdx)?.let { return it }

    // 2c) Nearest aligned line BELOW, guarded so it cannot steal the next account's header.
    findHeaderBelow(lines, accountLineIndices, headerMatches, lineIdx)?.let { return it }

    return InstitutionHit()
  }

  private fun findHeaderAbove(
    lines: List<PositionedLine>,
    accountLineIndices: Set<Int>,
    headerMatches: Array<InstitutionHit?>,
    numIdx: Int,
  ): InstitutionHit? {
    val numBounds = lines[numIdx].bounds
    if (numBounds != null) {
      var bestDist = Float.MAX_VALUE
      var best: InstitutionHit? = null
      for (j in lines.indices) {
        if (j == numIdx || j in accountLineIndices) continue
        val inst = headerMatches[j] ?: continue
        val hb = lines[j].bounds ?: continue
        if (hb.centerY >= numBounds.centerY) continue
        if (!isHorizontallyAligned(numBounds, hb)) continue
        val gap = numBounds.top - hb.bottom
        if (gap > MAX_ABOVE_GAP_FACTOR * maxOf(numBounds.height, hb.height, 1f)) continue
        val blocked = accountLineIndices.any { k ->
          if (k == numIdx) return@any false
          val kb = lines[k].bounds ?: return@any false
          isHorizontallyAligned(kb, numBounds) && isBetweenVertically(kb, hb, numBounds)
        }
        if (blocked) continue
        val dist = numBounds.centerY - hb.centerY
        if (dist < bestDist) {
          bestDist = dist
          best = inst
        }
      }
      return best
    }

    // Text-only fallback (no bounding boxes).
    for (j in (numIdx - 1) downTo maxOf(0, numIdx - MAX_ABOVE_LINES)) {
      if (j in accountLineIndices) break
      headerMatches[j]?.let { return it }
    }
    return null
  }

  private fun findHeaderBelow(
    lines: List<PositionedLine>,
    accountLineIndices: Set<Int>,
    headerMatches: Array<InstitutionHit?>,
    numIdx: Int,
  ): InstitutionHit? {
    val numBounds = lines[numIdx].bounds
    if (numBounds != null) {
      var bestDist = Float.MAX_VALUE
      var best: InstitutionHit? = null
      for (j in lines.indices) {
        if (j == numIdx || j in accountLineIndices) continue
        val inst = headerMatches[j] ?: continue
        val hb = lines[j].bounds ?: continue
        if (hb.centerY <= numBounds.centerY) continue
        if (!isHorizontallyAligned(numBounds, hb)) continue
        val gap = hb.top - numBounds.bottom
        if (gap > MAX_BELOW_GAP_FACTOR * maxOf(numBounds.height, hb.height, 1f)) continue
        val blocked = accountLineIndices.any k@{ k ->
          if (k == numIdx) return@k false
          val kb = lines[k].bounds ?: return@k false
          isHorizontallyAligned(kb, numBounds) && isBetweenVertically(kb, numBounds, hb)
        }
        if (blocked) continue

        // Ownership guard: do not steal a header that belongs to the account directly below it.
        var nearestBelowBounds: LineBounds? = null
        var nearestBelowDist = Float.MAX_VALUE
        for (k in accountLineIndices) {
          if (k == numIdx) continue
          val kb = lines[k].bounds ?: continue
          if (kb.centerY <= hb.centerY || !isHorizontallyAligned(kb, hb)) continue
          val d = kb.centerY - hb.centerY
          if (d < nearestBelowDist) {
            nearestBelowDist = d
            nearestBelowBounds = kb
          }
        }
        if (nearestBelowBounds != null) {
          val gapToOwnerBelow = (nearestBelowBounds.top - hb.bottom).coerceAtLeast(0f)
          if (gap.coerceAtLeast(0f) >= gapToOwnerBelow * 0.6f) continue
        }

        val dist = hb.centerY - numBounds.centerY
        if (dist < bestDist) {
          bestDist = dist
          best = inst
        }
      }
      return best
    }

    // Text-only fallback: stop if j sits directly above the next account number line.
    for (j in (numIdx + 1) until minOf(lines.size, numIdx + 1 + MAX_BELOW_LINES)) {
      if (j in accountLineIndices || (j + 1) in accountLineIndices) break
      headerMatches[j]?.let { return it }
    }
    return null
  }

  private fun isHorizontallyAligned(a: LineBounds, b: LineBounds): Boolean =
    minOf(a.right, b.right) - maxOf(a.left, b.left) > 0f

  private fun isBetweenVertically(mid: LineBounds, upper: LineBounds, lower: LineBounds): Boolean =
    mid.centerY > upper.centerY && mid.centerY < lower.centerY

  private fun matchInstitution(
    text: String,
    fuzzyBank: ((String) -> Bank?)?,
    fuzzyFintech: ((String) -> Fintech?)?,
  ): InstitutionHit {
    val exactBank = BankDirectory.findIn(text)
    val exactFintech = FintechDirectory.findIn(text)
    if (exactBank != null || exactFintech != null) {
      return InstitutionHit(bank = exactBank, fintech = exactFintech)
    }
    return InstitutionHit(
      bank = fuzzyBank?.invoke(text),
      fintech = fuzzyFintech?.invoke(text),
    )
  }

  private fun hasInstitution(c: NubanCandidate): Boolean = c.bank != null || c.fintech != null

  private fun isBetterMatch(next: NubanCandidate, prev: NubanCandidate): Boolean =
    next.confidence.ordinal < prev.confidence.ordinal ||
      (next.confidence.ordinal == prev.confidence.ordinal && hasInstitution(next) && !hasInstitution(prev))

  private fun countDigits(s: String): Int {
    var n = 0
    for (ch in s) if (ch in '0'..'9') n++
    return n
  }

  private fun normalize(raw: String): String? {
    val chars = raw.filter { it !in " -.+" }
    if (chars.count { it.isDigit() } < chars.length - 2) return null
    return chars.map { CONFUSABLE[it] ?: it }.joinToString("")
      .takeIf { s -> s.all(Char::isDigit) }
  }

  private fun nationalNumber(raw: String): String? {
    val s = normalize(raw) ?: return null
    return when {
      s.length == 13 && s.startsWith("234") -> s.substring(3)
      s.length == 11 && s.startsWith("0") -> s.substring(1)
      else -> null
    }
  }

  private fun classify(number: String, bareForm: Boolean, ctx: Context): NubanCandidate? {
    val bank = ctx.bank

    // Checksum-verified NUBAN always wins when the bank is known.
    if (bareForm && bank != null && NubanValidator.isValid(bank.code, number)) {
      return NubanCandidate(number, Kind.BANK_NUBAN, Confidence.HIGH, bank = bank)
    }

    val phoneShaped = WalletNumber.isPhoneShaped(number)
    if (phoneShaped && ctx.fintech != null) return wallet(number, bareForm, ctx)

    // A commercial bank / OFI is named but the checksum failed: likely a misread.
    if (bareForm && bank != null) {
      val fix = NubanValidator.singleDigitFix(bank.code, number)
      return if (fix != null || ctx.hasKeyword) {
        NubanCandidate(number, Kind.BANK_NUBAN, Confidence.LOW, bank = bank, suggestedFix = fix)
      } else null
    }

    if (phoneShaped) return wallet(number, bareForm, ctx)
    if (!bareForm) return null

    // Unknown bank: the checksum passing for some bank is weak evidence only.
    val passesSomeBank = NubanValidator.banksPassing(number).isNotEmpty()
    return when {
      passesSomeBank && ctx.hasKeyword -> NubanCandidate(number, Kind.BANK_NUBAN, Confidence.MEDIUM)
      passesSomeBank || ctx.hasKeyword -> NubanCandidate(number, Kind.BANK_NUBAN, Confidence.LOW)
      else -> null
    }
  }

  private fun wallet(number: String, bareForm: Boolean, ctx: Context): NubanCandidate? {
    val confidence = when {
      ctx.fintech != null -> Confidence.MEDIUM
      bareForm && ctx.hasKeyword -> Confidence.MEDIUM
      bareForm || ctx.hasKeyword -> Confidence.LOW
      else -> return null
    }
    return NubanCandidate(number, Kind.WALLET, confidence, fintech = ctx.fintech)
  }
}

/**
 * Temporal filter over the last [window] frames. Not thread-safe: call from one thread only.
 */
class FrameVoter(
  private val window: Int = 6,
  private val requiredHigh: Int = 2,
  private val required: Int = 3,
) {
  private val history = ArrayDeque<Map<String, NubanCandidate>>()

  fun submit(found: List<NubanCandidate>): List<NubanCandidate> {
    history.addLast(found.associateBy { it.number })
    if (history.size > window) history.removeFirst()

    val counts = HashMap<String, Int>()
    val latest = LinkedHashMap<String, NubanCandidate>()
    for (frame in history) {
      for ((number, candidate) in frame) {
        counts[number] = (counts[number] ?: 0) + 1
        val prev = latest[number]
        val hasName = candidate.bank != null || candidate.fintech != null
        val prevHasName = prev != null && (prev.bank != null || prev.fintech != null)
        if (prev == null ||
          candidate.confidence.ordinal < prev.confidence.ordinal ||
          (candidate.confidence.ordinal == prev.confidence.ordinal && hasName && !prevHasName)
        ) {
          latest[number] = candidate
        }
      }
    }

    return latest.values
      .filter { c ->
        val need = if (c.confidence == Confidence.HIGH) requiredHigh else required
        (counts[c.number] ?: 0) >= need
      }
      .sortedWith(
        compareBy<NubanCandidate>(
          { it.confidence.ordinal },
          { if (it.bank != null || it.fintech != null) 0 else 1 },
        )
      )
  }

  fun reset() = history.clear()
}

/**
 * Thread-safe wrapper supporting both legacy single-result calls and multi-account positioned calls.
 * [filter]/[filterMatches] run on the analyzer thread; [reset] may be called from the UI thread.
 */
class NubanFilter(window: Int = 6, requiredHigh: Int = 2, required: Int = 3) {
  private val lock = Any()
  private val voter = FrameVoter(window, requiredHigh, required)

  /** Legacy single-result helper. */
  fun filter(frameText: String): NubanCandidate? {
    val found = if (frameText.isBlank()) emptyList()
    else NubanExtractor.extractFromLines(frameText.lines()).map { it.candidate }
    return synchronized(lock) { voter.submit(found).firstOrNull() }
  }

  /** Multi-account live helper: returns all temporally confirmed matches currently visible in [lines]. */
  fun filterMatches(
    lines: List<PositionedLine>,
    fuzzyBank: ((String) -> Bank?)? = null,
    fuzzyFintech: ((String) -> Fintech?)? = null,
  ): List<LineMatch> {
    val current = if (lines.isEmpty()) emptyList()
    else NubanExtractor.extractFromPositionedLines(lines, fuzzyBank, fuzzyFintech)
    val byNumber = current.associateBy { it.candidate.number }
    val stable = synchronized(lock) { voter.submit(current.map { it.candidate }) }

    return stable
      .mapNotNull { candidate ->
        val lineIdx = byNumber[candidate.number]?.lineIndex ?: return@mapNotNull null
        LineMatch(candidate, lineIdx)
      }
      .sortedWith(
        compareBy<LineMatch>(
          { it.candidate.confidence.ordinal },
          { if (it.candidate.bank != null || it.candidate.fintech != null) 0 else 1 },
          { lines[it.lineIndex].bounds?.top ?: it.lineIndex.toFloat() },
          { it.candidate.number },
        )
      )
  }

  /** Multi-account still-image helper (no temporal voting). */
  fun pickStillMatches(
    lines: List<PositionedLine>,
    fuzzyBank: ((String) -> Bank?)? = null,
    fuzzyFintech: ((String) -> Fintech?)? = null,
  ): List<LineMatch> =
    if (lines.isEmpty()) emptyList()
    else NubanExtractor.extractFromPositionedLines(lines, fuzzyBank, fuzzyFintech)

  fun matchesBlock(blockText: String, candidate: NubanCandidate): Boolean =
    NubanExtractor.containsNumber(blockText, candidate.number)

  fun reset() = synchronized(lock) { voter.reset() }
}
