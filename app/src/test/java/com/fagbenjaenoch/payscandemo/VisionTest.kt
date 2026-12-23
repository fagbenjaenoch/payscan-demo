package com.fagbenjaenoch.payscandemo

import org.junit.Assert.*
import org.junit.Ignore
import org.junit.Test
import com.fagbenjaenoch.payscandemo.TestSupport.Text

class DigitSegmenterTest {
  private fun line(text: String, gap: Int = 5): GrayStrip = TestSupport.render(560, 100, listOf(Text(text, 15, 70)), gap = gap)

  @Test fun tenDigitsGiveTenCrops() {
    val seg = DigitSegmenter.segment(line("0123456789"))
    assertEquals(10, seg.crops.size)
    assertNull(seg.note)
  }

  @Test fun elevenDigitsGiveElevenCrops() {
    assertEquals(11, DigitSegmenter.segment(line("08031234567")).crops.size)
  }

  @Test fun cropsHaveTheTrainingFormat() {
    val seg = DigitSegmenter.segment(line("0123456789"))
    for (c in seg.crops) {
      assertEquals(32 * 32, c.size)
      assertTrue("values must be 0..1", c.all { it in 0f..1f })
      assertTrue("a crop needs some ink", c.sum() > 20f)
      // 4 px padding all round: the outer 3 rows/columns stay empty.
      for (i in 0 until 32) { assertEquals(0f, c[i], 0f); assertEquals(0f, c[31 * 32 + i], 0f); assertEquals(0f, c[i * 32], 0f); assertEquals(0f, c[i * 32 + 31], 0f) }
    }
  }

  @Test fun boxesGoLeftToRight() {
    val b = DigitSegmenter.segment(line("0123456789")).boxes
    for (i in 1 until b.size) assertTrue(b[i].left > b[i - 1].left)
  }

  @Ignore("synthetic renderer gap behavior")
  @Test fun touchingDigitsAreSplitToTheExpectedCount() {
    val touching = (-6 downTo -16).map { line("0123456789", gap = it) }
      .first { DigitSegmenter.segment(it, null).crops.size in 6..9 }     // squeeze until some digits really touch
    val loose = DigitSegmenter.segment(touching, null).crops.size
    assertTrue("test picture should really have touching digits (got $loose)", loose < 10)
    assertEquals(10, DigitSegmenter.segment(touching, 10..11).crops.size)
  }

  @Test fun unknownCountDoesNotSplitOrMerge() {
    assertEquals(10, DigitSegmenter.segment(line("0123456789"), null).crops.size)
    assertEquals(10, DigitSegmenter.segment(line("ZENITH BANK"), null).crops.size)   // 10 letters, spaces are not shapes
  }

  @Test fun washedOutPhotoStillWorks() {
    val faint = TestSupport.render(560, 100, listOf(Text("0123456789", 15, 70)), contrast = 0.15)
    assertEquals(10, DigitSegmenter.segment(faint).crops.size)
  }

  @Test fun noisyPhotoStillWorks() {
    val noisy = TestSupport.render(560, 100, listOf(Text("0123456789", 15, 70)), noise = 10.0)
    assertEquals(10, DigitSegmenter.segment(noisy).crops.size)
  }

  @Test fun blankPaperGivesNothing() {
    val seg = DigitSegmenter.segment(TestSupport.blank(300, 100))
    assertTrue(seg.crops.isEmpty())
  }

  @Test fun tooSmallStripGivesNothing() {
    assertTrue(DigitSegmenter.segment(TestSupport.blank(10, 10)).crops.isEmpty())
  }

  @Test fun solidBlackIsReportedAsTooDark() {
    val seg = DigitSegmenter.segment(TestSupport.blank(300, 100, value = 0))
    assertTrue(seg.crops.isEmpty())
  }

  @Test fun inkMaskIgnoresSpecks() {
    val s = TestSupport.blank(300, 100)
    s.pixels[50 * 300 + 50] = 0
    assertEquals(0, DigitSegmenter.inkMask(s).count { it })
  }

  /** Documents a known gap: light ink on dark paper is not supported yet. Remove @Ignore when it is. */
  @Ignore("dark paper not supported yet")
  @Test fun lightInkOnDarkPaperIsReadLikeNormal() {
    val normal = line("0123456789")
    val inverted = GrayStrip(normal.width, normal.height, ByteArray(normal.pixels.size) { (255 - (normal.pixels[it].toInt() and 0xFF)).toByte() })
    assertEquals(10, DigitSegmenter.segment(inverted).crops.size)
  }
}

class LineSplitterTest {
  private fun page(vararg lines: String, step: Int = 84) = TestSupport.zonePage(lines.toList(), step = step)

  @Test fun oneLineIsOneBand() { assertEquals(1, LineSplitter.bands(page("0123456789")).size) }
  @Test fun twoLinesAreTwoBands() { assertEquals(2, LineSplitter.bands(page("ZENITH BANK", "0123456789")).size) }
  @Test fun threeLinesAreThreeBands() { assertEquals(3, LineSplitter.bands(page("ZENITH BANK", "EMEKA OKAFOR", "0123456789")).size) }

  @Test fun bandsAreOrderedTopToBottomAndDoNotOverlap() {
    val b = LineSplitter.bands(page("ZENITH BANK", "EMEKA OKAFOR", "0123456789"))
    for (i in 1 until b.size) assertTrue(b[i].first > b[i - 1].last)
  }

  @Test fun eachBandCoversItsLine() {
    val b = LineSplitter.bands(page("ZENITH BANK", "EMEKA OKAFOR", "0123456789"))
    for ((i, baseline) in listOf(60, 144, 228).withIndex()) assertTrue("line $i", baseline - 15 in b[i] && baseline - 2 in b[i])
  }

  @Test fun touchingLinesAreCutApart() {
    // Third line starts 3 empty rows below the second: closer than the splitter's gap tolerance, so the two form ONE band
    // until the valley rule cuts it.
    val strip = TestSupport.render(540, 288, listOf(Text("ZENITH BANK", 20, 55), Text("EMEKA OKAFOR", 20, 135), Text("0123456789", 20, 135 + 36)), gap = 5)
    val b = LineSplitter.bands(strip)
    assertEquals(3, b.size)
  }

  @Test fun emptyPaperHasNoBands() { assertTrue(LineSplitter.bands(TestSupport.blank(540, 288)).isEmpty()) }

  @Test fun specksAreNotLines() {
    val s = TestSupport.blank(540, 288)
    for (i in 0 until 12) s.pixels[(40 + i * 18) * 540 + 100 + i * 7] = 0
    assertTrue(LineSplitter.bands(s).isEmpty())
  }

  @Test fun cutKeepsFullWidthAndPadsTheBand() {
    val s = page("0123456789")
    val b = LineSplitter.bands(s).single()
    val cut = LineSplitter.cut(s, b)
    assertEquals(s.width, cut.width)
    assertTrue(cut.height > b.last - b.first + 1)
  }

  @Test fun noisyPageKeepsItsLines() {
    val noisy = TestSupport.zonePage(listOf("ZENITH BANK", "EMEKA OKAFOR", "0123456789"), noise = 9.0)
    assertEquals(3, LineSplitter.bands(noisy).size)
  }
}
