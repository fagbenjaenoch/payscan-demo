package com.fagbenjaenoch.payscandemo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NubanMultiAccountTest {

  private fun bank(code: String): Bank =
    BankDirectory.banks.first { it.code == code }

  // ── NubanValidator (3-digit DMB + 6-digit OFI) ──────────────────────────────

  @Test
  fun checkDigit_and_isValid_supportThreeAndSixDigitBankCodes() {
    // 3-digit DMBs
    assertEquals(8, NubanValidator.checkDigit("058", "000000001")) // GTBank
    assertTrue(NubanValidator.isValid("058", "0000000018"))
    assertEquals(5, NubanValidator.checkDigit("057", "200000001")) // Zenith Bank
    assertTrue(NubanValidator.isValid("057", "2000000015"))
    assertEquals(4, NubanValidator.checkDigit("044", "012345678")) // Access Bank
    assertTrue(NubanValidator.isValid("044", "0123456784"))

    // 6-digit OFI/PMB codes (15-digit seed: 3,7,3 repeating)
    // 900123 -> 27+0+0+3+14+9 = 53; 012345678 -> 156; total = 209 -> check digit 1
    assertEquals(1, NubanValidator.checkDigit("900123", "012345678"))
    assertTrue(NubanValidator.isValid("900123", "0123456781"))
    assertFalse(NubanValidator.isValid("900123", "0123456782"))

    // Remainder 0 maps to check digit 0 (not 10): 53 + 9*3 = 80
    assertEquals(0, NubanValidator.checkDigit("900123", "000000009"))
    assertTrue(NubanValidator.isValid("900123", "0000000090"))

    // Invalid bank codes fail cleanly without throwing
    assertFalse(NubanValidator.isValid("05", "0000000018"))
    assertFalse(NubanValidator.isValid("0589", "0000000018"))
    assertFalse(NubanValidator.isValid("05A", "0000000018"))
  }

  @Test
  fun checkDigit_rejectsUnsupportedLengths() {
    assertTrue(runCatching { NubanValidator.checkDigit("0581", "000000001") }.isFailure)
    assertTrue(runCatching { NubanValidator.checkDigit("058", "00000001") }.isFailure)
  }

  @Test
  fun singleDigitFix_returnsUniqueLookalikeCorrection() {
    assertEquals("0000000018", NubanValidator.singleDigitFix("058", "0000000013"))
  }

  // ── NubanExtractor.extractFromPositionedLines ───────────────────────────────

  @Test
  fun stackedThreeAccountFlyer_pairsEachAccountWithItsOwnHeaderTopToBottom() {
    val lines = listOf(
      PositionedLine("Account Name: RCCG HOLY GHOST SERVICE", LineBounds(20f, 0f, 400f, 20f)),
      PositionedLine("GTBank", LineBounds(20f, 40f, 200f, 60f)),
      PositionedLine("0000000018", LineBounds(20f, 65f, 260f, 95f)),
      PositionedLine("Zenith Bank", LineBounds(20f, 115f, 220f, 135f)),
      PositionedLine("2000000015", LineBounds(20f, 140f, 260f, 170f)),
      PositionedLine("Access Bank", LineBounds(20f, 190f, 220f, 210f)),
      PositionedLine("0123456784", LineBounds(20f, 215f, 260f, 245f)),
    )

    val matches = NubanExtractor.extractFromPositionedLines(lines)
    assertEquals(3, matches.size)

    assertEquals("0000000018", matches[0].candidate.number)
    assertEquals("058", matches[0].candidate.bank?.code)
    assertEquals(Confidence.HIGH, matches[0].candidate.confidence)
    assertEquals(2, matches[0].lineIndex)

    assertEquals("2000000015", matches[1].candidate.number)
    assertEquals("057", matches[1].candidate.bank?.code)
    assertEquals(Confidence.HIGH, matches[1].candidate.confidence)
    assertEquals(4, matches[1].lineIndex)

    assertEquals("0123456784", matches[2].candidate.number)
    assertEquals("044", matches[2].candidate.bank?.code)
    assertEquals(Confidence.HIGH, matches[2].candidate.confidence)
    assertEquals(6, matches[2].lineIndex)
  }

  @Test
  fun twoColumnLayout_doesNotBleedAcrossColumnsEvenWhenCloserVertically() {
    val lines = listOf(
      PositionedLine("GTBank", LineBounds(0f, 10f, 200f, 30f)),
      PositionedLine("0000000018", LineBounds(0f, 60f, 200f, 90f)),
      // Closer vertically to col-1's number, but horizontally disjoint (260..460 vs 0..200)
      PositionedLine("Zenith", LineBounds(260f, 40f, 460f, 60f)),
      PositionedLine("2000000015", LineBounds(260f, 70f, 460f, 100f)),
    )

    val matches = NubanExtractor.extractFromPositionedLines(lines)
    assertEquals(2, matches.size)
    assertEquals("0000000018", matches[0].candidate.number)
    assertEquals("058", matches[0].candidate.bank?.code)
    assertEquals("2000000015", matches[1].candidate.number)
    assertEquals("057", matches[1].candidate.bank?.code)
  }

  @Test
  fun sameLineMultipleAccounts_slicesEachAccountToItsOwnBank() {
    val lines = listOf(PositionedLine("GTBank 0000000018 | Zenith 2000000015"))

    val matches = NubanExtractor.extractFromPositionedLines(lines)
    assertEquals(2, matches.size)
    assertEquals("0000000018", matches[0].candidate.number)
    assertEquals("058", matches[0].candidate.bank?.code)
    assertEquals("2000000015", matches[1].candidate.number)
    assertEquals("057", matches[1].candidate.bank?.code)
  }

  @Test
  fun belowHeaderFallback_ownershipGuardPreventsStealingNextAccountsHeader() {
    val lines = listOf(
      PositionedLine("0123456784", LineBounds(20f, 100f, 260f, 130f)), // gap to GTBank = 30
      PositionedLine("GTBank", LineBounds(20f, 160f, 220f, 180f)),     // gap to 0000000018 = 10
      PositionedLine("0000000018", LineBounds(20f, 190f, 260f, 220f)),
    )

    val matches = NubanExtractor.extractFromPositionedLines(lines)
    assertEquals(2, matches.size)

    // HIGH sorts first
    assertEquals("0000000018", matches[0].candidate.number)
    assertEquals("058", matches[0].candidate.bank?.code)
    assertEquals(Confidence.HIGH, matches[0].candidate.confidence)

    // Upper account must NOT steal "GTBank"
    assertEquals("0123456784", matches[1].candidate.number)
    assertNull(matches[1].candidate.bank)
    assertEquals(Confidence.LOW, matches[1].candidate.confidence)
  }

  @Test
  fun belowHeaderFallback_allowsHeaderClearlyAttachedToUpperAccount() {
    val lines = listOf(
      PositionedLine("0000000018", LineBounds(20f, 100f, 260f, 130f)),
      PositionedLine("GTBank", LineBounds(20f, 135f, 220f, 155f)),      // gap above=5, below=155
      PositionedLine("Zenith Bank", LineBounds(20f, 280f, 220f, 300f)),
      PositionedLine("2000000015", LineBounds(20f, 310f, 260f, 340f)),
    )

    val matches = NubanExtractor.extractFromPositionedLines(lines)
    assertEquals(2, matches.size)
    assertEquals("058", matches[0].candidate.bank?.code)
    assertEquals(Confidence.HIGH, matches[0].candidate.confidence)
    assertEquals("057", matches[1].candidate.bank?.code)
    assertEquals(Confidence.HIGH, matches[1].candidate.confidence)
  }

  @Test
  fun fuzzyBankCallback_appliesPerLineWithoutBleedingToOtherAccounts() {
    val lines = listOf(
      PositionedLine("ZEN1TH BANK", LineBounds(20f, 10f, 220f, 30f)),
      PositionedLine("2000000015", LineBounds(20f, 35f, 260f, 65f)),
      PositionedLine("0123456784", LineBounds(20f, 140f, 260f, 170f)),
    )
    val fuzzyBank: (String) -> Bank? = { text ->
      if ("ZEN1TH" in text) bank("057") else null
    }

    val matches = NubanExtractor.extractFromPositionedLines(lines, fuzzyBank = fuzzyBank)
    assertEquals(2, matches.size)
    assertEquals("2000000015", matches[0].candidate.number)
    assertEquals("057", matches[0].candidate.bank?.code)
    assertEquals(Confidence.HIGH, matches[0].candidate.confidence)

    assertEquals("0123456784", matches[1].candidate.number)
    assertNull(matches[1].candidate.bank)
    assertEquals(Confidence.LOW, matches[1].candidate.confidence)
  }

  @Test
  fun documentWideKeyword_upgradesUnknownBankChecksumPassToMedium() {
    val lines = listOf(
      PositionedLine("Account Details", LineBounds(20f, 0f, 220f, 20f)),
      PositionedLine("0123456784", LineBounds(20f, 60f, 260f, 90f)),
    )

    val matches = NubanExtractor.extractFromPositionedLines(lines)
    assertEquals(1, matches.size)
    assertNull(matches[0].candidate.bank)
    assertEquals(Confidence.MEDIUM, matches[0].candidate.confidence)
  }

  @Test
  fun duplicateNumber_keepsHigherConfidenceNamedMatch() {
    // Text-only fallback: line 0 cannot steal line 2 because line 3 sits immediately below line 2.
    val lines = listOf(
      PositionedLine("0000000018"),
      PositionedLine("note"),
      PositionedLine("GTBank"),
      PositionedLine("0000000018"),
    )

    val matches = NubanExtractor.extractFromPositionedLines(lines)
    assertEquals(1, matches.size)
    assertEquals(3, matches[0].lineIndex)
    assertEquals("058", matches[0].candidate.bank?.code)
    assertEquals(Confidence.HIGH, matches[0].candidate.confidence)
  }

  // ── FrameVoter & NubanFilter ────────────────────────────────────────────────

  @Test
  fun frameVoter_preservesNamedInstitutionOnEqualConfidenceTie() {
    val voter = FrameVoter(window = 4, requiredHigh = 1, required = 2)
    val unnamed = NubanCandidate("0123456784", Kind.BANK_NUBAN, Confidence.LOW, bank = null)
    val named = NubanCandidate("0123456784", Kind.BANK_NUBAN, Confidence.LOW, bank = bank("044"))

    assertTrue(voter.submit(listOf(unnamed)).isEmpty())

    val frame2 = voter.submit(listOf(named))
    assertEquals(1, frame2.size)
    assertEquals("044", frame2[0].bank?.code)

    // Glary frame losing the bank header must not wipe out the already-read bank name
    val frame3 = voter.submit(listOf(unnamed))
    assertEquals(1, frame3.size)
    assertEquals("044", frame3[0].bank?.code)
  }

  @Test
  fun nubanFilter_filterMatches_votesAndFiltersToCurrentlyVisibleLines() {
    val filter = NubanFilter(window = 4, requiredHigh = 1, required = 2)
    val fullFrame = listOf(
      PositionedLine("GTBank", LineBounds(20f, 10f, 200f, 30f)),
      PositionedLine("0000000018", LineBounds(20f, 35f, 260f, 65f)),
      PositionedLine("0123456784", LineBounds(20f, 140f, 260f, 170f)),
    )

    // Frame 1: HIGH confirms immediately; LOW waits for frame 2
    val first = filter.filterMatches(fullFrame)
    assertEquals(listOf("0000000018"), first.map { it.candidate.number })
    assertEquals(1, first[0].lineIndex)

    // Frame 2: both confirmed, sorted HIGH -> LOW
    val second = filter.filterMatches(fullFrame)
    assertEquals(listOf("0000000018", "0123456784"), second.map { it.candidate.number })
    assertEquals(listOf(1, 2), second.map { it.lineIndex })

    // Frame 3: GTBank account leaves frame; only the visible account is returned with updated lineIndex
    val scrolledFrame = listOf(PositionedLine("0123456784", LineBounds(20f, 40f, 260f, 70f)))
    val third = filter.filterMatches(scrolledFrame)
    assertEquals(listOf("0123456784"), third.map { it.candidate.number })
    assertEquals(0, third[0].lineIndex)
  }

  @Test
  fun nubanFilter_pickStillMatches_returnsAllMatchesWithoutTemporalVoting() {
    val filter = NubanFilter()
    val lines = listOf(
      PositionedLine("GTBank", LineBounds(20f, 10f, 200f, 30f)),
      PositionedLine("0000000018", LineBounds(20f, 35f, 260f, 65f)),
      PositionedLine("0123456784", LineBounds(20f, 140f, 260f, 170f)),
    )

    val still = filter.pickStillMatches(lines)
    assertEquals(listOf("0000000018", "0123456784"), still.map { it.candidate.number })
  }
}
