package com.example.payscandemo

import kotlin.math.max
import kotlin.math.min

/** What a piece of handwritten text turned out to be. Both null = no known bank or fintech. */
class NameMatch(val text: String, val bank: Bank?, val fintech: Fintech?, val distance: Int)

/**
 * Turns the letters the classifier read ("ZENlTH BANK", "G7B") into a bank or fintech by forgiving
 * edit distance against the alias lists in [BankDirectory] and [FintechDirectory]. Pure Kotlin.
 *
 * Rules that keep it from guessing wildly:
 *  - spaces are ignored on both sides ("FIRST BANK" == "FIRSTBANK");
 *  - allowed mistakes grow with length: 0 for <=3 letters, 1 for 4..7, 2 for 8..12, 3 beyond;
 *  - the text may also CONTAIN the alias ("ACCESS BANK PLC"): the best window of the alias's length is used;
 *  - the fewest mistakes wins, then the longer alias; when two different banks still tie nothing is returned.
 */
object NameMatcher {
  fun match(rawText: String): NameMatch {
    val text = rawText.uppercase().filter { it in 'A'..'Z' }
    if (text.length < 3) return NameMatch(rawText, null, null, Int.MAX_VALUE)

    var bestDist = Int.MAX_VALUE
    var bestBank: Bank? = null
    var bestFin: Fintech? = null
    var bestLen = 0
    var tie = false

    fun consider(alias: String, bank: Bank?, fin: Fintech?) {
      val a = alias.uppercase().filter { it in 'A'..'Z' }
      if (a.length < 3) return
      val allowed = allowedMistakes(a.length)
      val d = bestWindowDistance(a, text)
      if (d > allowed) return
      // Fewer mistakes wins; with equal mistakes the longer alias wins (more letters matched = more evidence).
      val better = d < bestDist || (d == bestDist && a.length > bestLen)
      if (better) { bestDist = d; bestLen = a.length; bestBank = bank; bestFin = fin; tie = false }
      else if (d == bestDist && a.length == bestLen && (bank != bestBank || fin != bestFin)) tie = true
    }
    for (b in BankDirectory.banks) for (al in b.aliases) consider(al, b, null)
    for (f in FintechDirectory.fintechs) for (al in f.aliases) consider(al, null, f)

    if (tie || bestDist == Int.MAX_VALUE) return NameMatch(rawText, null, null, bestDist)
    return NameMatch(rawText, bestBank, bestFin, bestDist)
  }

  private fun allowedMistakes(len: Int) = when {
    len <= 3 -> 0
    len <= 7 -> 1
    len <= 12 -> 2
    else -> 3
  }

  /** Smallest edit distance between [alias] and any substring of [text] (a "fuzzy contains"). */
  fun bestWindowDistance(alias: String, text: String): Int {
    // Sellers' algorithm: first row is zero so a match may start anywhere in text.
    var prev = IntArray(text.length + 1)
    for (i in 1..alias.length) {
      val cur = IntArray(text.length + 1)
      cur[0] = i
      for (j in 1..text.length) {
        val sub = prev[j - 1] + if (alias[i - 1] == text[j - 1]) 0 else 1
        cur[j] = min(sub, min(prev[j] + 1, cur[j - 1] + 1))
      }
      prev = cur
    }
    return prev.min()
  }
}
