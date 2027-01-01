package com.fagbenjaenoch.payscandemo

import android.graphics.RectF
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MultiAccountIntegrationTest {

  @get:Rule
  val composeRule = createComposeRule()

  // ── HandwritingNubanFilter + NameMatcher + RectF integration ────────────────

  @Test
  fun handwritingNubanFilter_matchesExactAndFuzzyBanksWithoutCrossAccountBleed() {
    val filter = HandwritingNubanFilter(window = 4, requiredHigh = 1, required = 2)
    val lines = listOf(
      PaddleLine("GTBank", "GTBank", RectF(20f, 10f, 200f, 30f), 0.96f, DecodeMode.LETTERS_ONLY),
      PaddleLine("0000000018", "0000000018", RectF(20f, 35f, 260f, 65f), 0.98f, DecodeMode.DIGITS_ONLY),
      PaddleLine("ZENlTH BANK", "ZENlTH BANK", RectF(20f, 100f, 230f, 120f), 0.91f, DecodeMode.LETTERS_ONLY),
      PaddleLine("2000000015", "2000000015", RectF(20f, 125f, 260f, 155f), 0.97f, DecodeMode.DIGITS_ONLY),
      PaddleLine("0123456784", "0123456784", RectF(20f, 220f, 260f, 250f), 0.94f, DecodeMode.DIGITS_ONLY),
    )

    // Still path returns all 3 without waiting for temporal voting
    val still = filter.pickStillMatches(lines)
    assertEquals(3, still.size)
    assertEquals("0000000018", still[0].candidate.number)
    assertEquals("058", still[0].candidate.bank?.code)
    assertEquals("2000000015", still[1].candidate.number)
    assertEquals("057", still[1].candidate.bank?.code)
    assertEquals("0123456784", still[2].candidate.number)
    assertNull(still[2].candidate.bank)

    // Live path: frame 1 emits the two HIGH accounts immediately, frame 2 adds the LOW one
    val frame1 = filter.filterMatches(lines)
    assertEquals(listOf("0000000018", "2000000015"), frame1.map { it.candidate.number })

    val frame2 = filter.filterMatches(lines)
    assertEquals(listOf("0000000018", "2000000015", "0123456784"), frame2.map { it.candidate.number })
  }

  // ── MultiNubanCard & NubanResultCard Compose UI integration ─────────────────

  @Test
  fun multiNubanCard_rendersRowsAndDispatchesSelectCopyFixAndDismiss() {
    val gtb = BankDirectory.banks.first { it.code == "058" }
    val nubans = listOf(
      DetectedNuban(
        NubanCandidate("0000000018", Kind.BANK_NUBAN, Confidence.HIGH, bank = gtb),
        box = null,
      ),
      DetectedNuban(
        NubanCandidate("0000000013", Kind.BANK_NUBAN, Confidence.LOW, bank = null, suggestedFix = "0000000018"),
        box = null,
      ),
    )

    var selected: String? = null
    val copied = mutableListOf<String>()
    var dismissed = false

    composeRule.setContent {
      MultiNubanCard(
        nubans = nubans,
        activeNumber = "0000000018",
        onSelect = { selected = it },
        onCopyAccount = { copied += it },
        onDismiss = { dismissed = true },
      )
    }

    composeRule.onNodeWithText("2 ACCOUNTS FOUND").assertIsDisplayed()
    composeRule.onNodeWithText("GTBANK").assertIsDisplayed()
    composeRule.onNodeWithText("UNKNOWN BANK").assertIsDisplayed()

    composeRule.onNodeWithText("0000000013").performClick()
    assertEquals("0000000013", selected)

    composeRule.onNodeWithContentDescription("Copy 0000000018").performClick()
    composeRule.onNodeWithText("Possible fix: 0000000018 (tap to copy)").performClick()
    assertEquals(listOf("0000000018", "0000000018"), copied)

    composeRule.onNodeWithContentDescription("Retake").performClick()
    assertTrue(dismissed)
  }

  @Test
  fun nubanResultCard_showsExtraCountChipAndTriggersPickAll() {
    val gtb = BankDirectory.banks.first { it.code == "058" }
    val candidate = NubanCandidate("0000000018", Kind.BANK_NUBAN, Confidence.HIGH, bank = gtb)
    var pickAllClicked = false

    composeRule.setContent {
      NubanResultCard(
        candidate = candidate,
        isFrozen = false,
        extraCount = 2,
        onPickAll = { pickAllClicked = true },
        onCopyAccount = {},
        onDismiss = {},
        onVerify = {},
      )
    }

    composeRule.onNodeWithText("+2 more found • Freeze to pick all")
      .assertIsDisplayed()
      .performClick()
    assertTrue(pickAllClicked)
  }
}
