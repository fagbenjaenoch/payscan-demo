package com.fagbenjaenoch.payscandemo

import org.junit.Assert.*
import org.junit.BeforeClass
import org.junit.Test

/**
 * The whole handwriting reader on rendered pictures: real LineSplitter, DigitSegmenter, HandwritingReader,
 * NameMatcher and HandwritingInterpreter. Only the classifier is a stand-in (nearest template), so these
 * tests catch wiring and regression problems, not the accuracy of the real TFLite model.
 */
class PipelineIntegrationTest {
  companion object {
    lateinit var model: TestSupport.TemplateModel
    @BeforeClass @JvmStatic fun buildModel() { model = TestSupport.TemplateModel() }
  }

  private val zenith = TestSupport.validNuban("057", "123456789")
  private val gtb = TestSupport.validNuban("058", "000000001")

  private fun read(lines: List<String>, noise: Double = 0.0, contrast: Double = 1.0, gap: Int = 5, reader: HandwritingReader = HandwritingReader(model)) =
    reader.read(TestSupport.zonePage(lines, noise = noise, contrast = contrast, gap = gap))

  @Test fun bankThenNameThenNumber() {
    val r = read(listOf("ZENITH BANK", "EMEKA OKAFOR", zenith))
    assertEquals(r.note, ReadStatus.OK, r.status)
    assertEquals(zenith, r.candidate!!.number)
    assertEquals("Zenith Bank", r.candidate!!.bank?.name)
    assertEquals(Confidence.HIGH, r.candidate!!.confidence)
  }

  @Test fun numberThenBank() {
    val r = read(listOf(gtb, "GTB"))
    assertEquals(gtb, r.candidate!!.number); assertEquals("GTBank", r.candidate!!.bank?.name)
  }

  @Test fun nameThenNumberThenBank() {
    val r = read(listOf("EMEKA OKAFOR", zenith, "ZENITH BANK"))
    assertEquals(zenith, r.candidate!!.number); assertEquals("Zenith Bank", r.candidate!!.bank?.name)
  }

  @Test fun numberOnAccountNameLineOrderDoesNotMatter() {
    val r = read(listOf(zenith, "EMEKA OKAFOR", "ZENITH BANK"))
    assertEquals(zenith, r.candidate!!.number); assertEquals("Zenith Bank", r.candidate!!.bank?.name)
  }

  @Test fun bankAndNumberOnTheSameLine() {
    val r = read(listOf("GTB $gtb"))
    assertEquals(r.note, ReadStatus.OK, r.status)
    assertEquals(gtb, r.candidate!!.number); assertEquals("GTBank", r.candidate!!.bank?.name)
  }

  @Test fun numberWrittenInGroups() {
    val grouped = zenith.substring(0, 4) + " " + zenith.substring(4, 7) + " " + zenith.substring(7)
    val r = read(listOf("ZENITH BANK", grouped))
    assertEquals(zenith, r.candidate!!.number)
  }

  @Test fun numberAloneIsLowWithNoBank() {
    val r = read(listOf(zenith))
    assertEquals(ReadStatus.OK, r.status)
    assertNull(r.candidate!!.bank)
    assertEquals(Confidence.LOW, r.candidate!!.confidence)
  }

  @Test fun walletWithFintechName() {
    val r = read(listOf("OPAY", "8031234567"))
    assertEquals(Kind.WALLET, r.candidate!!.kind)
    assertEquals("OPay", r.candidate!!.fintech?.name)
    assertEquals("8031234567", r.candidate!!.number)
  }

  @Test fun phoneStyleNumberWithLeadingZero() {
    val r = read(listOf("OPAY", "08031234567"))
    assertEquals("8031234567", r.candidate!!.number)
  }

  @Test fun accountNameOnlyGivesNoNumber() {
    val r = read(listOf("EMEKA OKAFOR"))
    assertEquals(ReadStatus.NO_NUMBER, r.status)
    assertNull(r.name?.bank)
  }

  @Test fun otherWordsAndShortNumbersAreIgnored() {
    val r = read(listOf("ZENITH BANK", "TOTAL 25000", zenith))
    assertEquals(zenith, r.candidate!!.number)
  }

  @Test fun washedOutAndNoisyPhotosStillWork() {
    val r = read(listOf("ZENITH BANK", "EMEKA OKAFOR", zenith), noise = 6.0, contrast = 0.35)
    assertEquals(r.note, zenith, r.candidate?.number)
    assertEquals("Zenith Bank", r.candidate?.bank?.name)
  }

  @Test fun theSameFrameManyTimesIsStable() {
    val reader = HandwritingReader(model)
    var r: HandwritingResult? = null
    repeat(6) { r = read(listOf("ZENITH BANK", "EMEKA OKAFOR", zenith), reader = reader) }
    assertEquals(zenith, r!!.candidate!!.number)
    assertEquals("Zenith Bank", r!!.name?.bank?.name)
  }

  @Test fun changingThePageStartsOver() {
    val reader = HandwritingReader(model)
    repeat(4) { read(listOf("ZENITH BANK", zenith), reader = reader) }
    reader.reset()
    val r = read(listOf("GTB", gtb), reader = reader)
    assertEquals(gtb, r.candidate!!.number); assertEquals("GTBank", r.candidate!!.bank?.name)
  }

  @Test fun aWrongDigitIsFlaggedByTheChecksumNotAccepted() {
    val bad = zenith.dropLast(1) + ((zenith.last() - '0' + 1) % 10)
    val r = read(listOf("ZENITH BANK", bad))
    assertEquals(bad, r.candidate!!.number)
    assertEquals(Confidence.LOW, r.candidate!!.confidence)
  }

  @Test fun readingStaysFast() {
    val strip = TestSupport.zonePage(listOf("ZENITH BANK", "EMEKA OKAFOR", zenith))
    val reader = HandwritingReader(model)
    repeat(3) { reader.read(strip) }                      // warm up the JIT
    val t0 = System.nanoTime(); repeat(10) { reader.read(strip) }
    val perFrame = (System.nanoTime() - t0) / 10 / 1_000_000
    assertTrue("a frame took ${perFrame}ms (model excluded); the budget is generous on purpose", perFrame < 250)
  }
}
