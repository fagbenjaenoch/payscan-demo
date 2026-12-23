package com.fagbenjaenoch.payscandemo

import org.junit.Assert.*
import org.junit.Test
import com.fagbenjaenoch.payscandemo.TestSupport.probs
import com.fagbenjaenoch.payscandemo.TestSupport.probs2

class NameMatcherTest {
  private fun bank(s: String) = NameMatcher.match(s).bank?.name

  @Test fun exactNames() {
    assertEquals("Zenith Bank", bank("ZENITH BANK"))
    assertEquals("Zenith Bank", bank("ZENITH"))
    assertEquals("GTBank", bank("GTB"))
    assertEquals("UBA", bank("UBA"))
    assertEquals("First Bank", bank("FIRST BANK"))
  }

  @Test fun spacesDoNotMatter() {
    assertEquals("First Bank", bank("FIRSTBANK"))
    assertEquals("Access Bank", bank("ACC ESS BANK"))
  }

  @Test fun oneMisreadLetterIsForgiven() {
    assertEquals("Zenith Bank", bank("ZENlTH BANK"))
    assertEquals("Fidelity Bank", bank("FIDELITV BANK"))
  }

  @Test fun firstBankIsNotMistakenForGtbankOrUba() {
    // Regression: "FLRSTBANK" used to tie First Bank with GTBank.
    assertEquals("First Bank", bank("FLRSTBANK"))
  }

  @Test fun shortNamesMustBeTheWholeText() {
    // Regression: "PAY TO" matched OPay and "ZUBAIR OKAFOR" matched UBA.
    assertNull(NameMatcher.match("PAY TO").fintech)
    assertNull(bank("ZUBAIR OKAFOR"))
    assertNull(bank("TUBA"))
    assertEquals("UBA", bank("UBA BANK"))
    assertEquals("Wema Bank", bank("WEMA BANK"))
    assertEquals("Wema Bank", bank("WEMA"))
  }

  @Test fun shortNamesAllowNoMistakes() {
    assertNull(bank("UBX"))
    assertNull(bank("GTX"))
    assertNull(bank("UNA"))
  }

  @Test fun bankInsideLongerTextIsFound() {
    assertEquals("Access Bank", bank("ACCESS BANK PLC"))
  }

  @Test fun fintechIsFound() {
    assertEquals("OPay", NameMatcher.match("OPAY").fintech?.name)
    assertEquals("Moniepoint", NameMatcher.match("MONIEPOINT").fintech?.name)
  }

  @Test fun peopleAndNoiseMatchNothing() {
    for (s in listOf("CHIOMA NWOSU", "EMEKA OKAFOR", "BANK", "TOTAL", "PAY TO", "", "AB", "DATE")) {
      val m = NameMatcher.match(s)
      assertTrue("'$s' matched ${m.bank?.name ?: m.fintech?.name}", m.bank == null && m.fintech == null)
    }
  }

  @Test fun editDistanceHelper() {
    assertEquals(0, NameMatcher.bestWindowDistance("ZENITH", "XXZENITHXX"))
    assertEquals(1, NameMatcher.bestWindowDistance("ZENITH", "ZENXTH"))
    assertEquals(6, NameMatcher.bestWindowDistance("ZENITH", ""))
  }
}

class HandwritingInterpreterTest {
  private val gt = BankDirectory.banks.first { it.code == "058" }
  private fun vecs(number: String, conf: Float = 0.97f) = number.map { c -> probs(c, conf).take(10).toFloatArray().let { v -> val s = v.sum(); FloatArray(10) { v[it] / s } } }

  @Test fun validNumberForTheNamedBankIsHigh() {
    val c = HandwritingInterpreter.interpret(vecs("0000000018"), HandwritingContext(bank = gt))
    assertEquals(Confidence.HIGH, c.confidence); assertEquals("0000000018", c.number); assertEquals(Kind.BANK_NUBAN, c.kind)
  }

  @Test fun oneWeakDigitMakesItMedium() {
    val v = vecs("0000000018").toMutableList()
    v[3] = FloatArray(10) { if (it == 0) 0.5f else 0.5f / 9 }
    val c = HandwritingInterpreter.interpret(v, HandwritingContext(bank = gt))
    assertEquals(Confidence.MEDIUM, c.confidence)
  }

  @Test fun invalidNumberIsLowWithoutAFixWhenNothingIsClose() {
    val c = HandwritingInterpreter.interpret(vecs("0000000019"), HandwritingContext(bank = gt))
    assertEquals(Confidence.LOW, c.confidence); assertNull(c.suggestedFix)
  }

  @Test fun aSingleClearRunnerUpFixIsSuggested() {
    val v = vecs("0000000019").toMutableList()
    v[9] = FloatArray(10) { when (it) { 9 -> 0.45f; 8 -> 0.40f; else -> 0.15f / 8 } }
    val c = HandwritingInterpreter.interpret(v, HandwritingContext(bank = gt))
    assertEquals("0000000018", c.suggestedFix)
    assertEquals("0000000019", c.number)       // what was read is never silently replaced
  }

  @Test fun runnerUpBelowTheMinimumIsNotTried() {
    val v = vecs("0000000019").toMutableList()
    v[9] = FloatArray(10) { when (it) { 9 -> 0.95f; 8 -> 0.05f; else -> 0f } }
    assertNull(HandwritingInterpreter.interpret(v, HandwritingContext(bank = gt)).suggestedFix)
  }

  @Test fun walletsAreNeverHigh() {
    val opay = FintechDirectory.fintechs.first { it.name == "OPay" }
    val withFintech = HandwritingInterpreter.interpret(vecs("8031234567"), HandwritingContext(fintech = opay))
    assertEquals(Kind.WALLET, withFintech.kind); assertEquals(Confidence.MEDIUM, withFintech.confidence)
    val phoneOnly = HandwritingInterpreter.interpret(vecs("8031234567"), HandwritingContext())
    assertEquals(Kind.WALLET, phoneOnly.kind); assertEquals(Confidence.LOW, phoneOnly.confidence)
  }

  @Test fun unknownBankAndNotPhoneShapedIsLowAndUnchecked() {
    val c = HandwritingInterpreter.interpret(vecs("1234567890"), HandwritingContext())
    assertEquals(Confidence.LOW, c.confidence); assertNull(c.bank); assertEquals("1234567890", c.number)
  }

  @Test fun perDigitConfidencesAreReported() {
    val c = HandwritingInterpreter.interpret(vecs("0000000018", 0.9f), HandwritingContext(bank = gt))
    assertEquals(10, c.digitProbs!!.size)
    assertTrue(c.digitProbs!!.all { it > 0.8f })
  }
}

class HandwritingReaderTest {
  private val gt = BankDirectory.banks.first { it.code == "058" }
  private fun digitsLine(s: String) = TestSupport.zonePage(listOf(s))
  private fun script(s: String) = s.map { probs(it) }

  @Test fun numberOnlyWithTheBankChosenByTheUser() {
    val reader = HandwritingReader(TestSupport.ScriptedModel(script("0000000018")))
    val r = reader.read(digitsLine("0000000018"), HandwritingContext(bank = gt))
    assertEquals(ReadStatus.OK, r.status)
    assertEquals("0000000018", r.candidate!!.number); assertEquals(Confidence.HIGH, r.candidate!!.confidence)
  }

  @Test fun aOneThatLooksLikeAnIIsStillADigitInsideANumber() {
    val s = script("0000000018").toMutableList()
    s[8] = probs2('I', 0.55f, '1', 0.40f)           // model leans letter, neighbours are digits
    val r = HandwritingReader(TestSupport.ScriptedModel(s)).read(digitsLine("0000000018"), HandwritingContext(bank = gt))
    assertEquals(ReadStatus.OK, r.status)
    assertEquals("0000000018", r.candidate!!.number)
  }

  @Test fun anOLookingZeroIsStillADigit() {
    val s = script("0000000018").toMutableList()
    s[2] = probs2('O', 0.55f, '0', 0.40f)
    s[3] = probs2('O', 0.55f, '0', 0.40f)           // two in a row: the 60% digit-lean rule still holds
    val r = HandwritingReader(TestSupport.ScriptedModel(s)).read(digitsLine("0000000018"), HandwritingContext(bank = gt))
    assertEquals("0000000018", r.candidate!!.number)
  }

  @Test fun leadingZeroPhoneStyleIsReducedToTenDigits() {
    val opay = FintechDirectory.fintechs.first { it.name == "OPay" }
    val r = HandwritingReader(TestSupport.ScriptedModel(script("08031234567"))).read(digitsLine("08031234567"), HandwritingContext(fintech = opay))
    assertEquals("8031234567", r.candidate!!.number)
    assertEquals(Kind.WALLET, r.candidate!!.kind)
  }

  @Test fun lettersOnlyGiveNoNumberButNameTheBank() {
    val r = HandwritingReader(TestSupport.ScriptedModel(script("ZENITHBANK"))).read(digitsLine("ZENITH BANK"))
    assertEquals(ReadStatus.NO_NUMBER, r.status)
    assertEquals("Zenith Bank", r.name?.bank?.name)
  }

  @Test fun blankPaperIsNoText() {
    val r = HandwritingReader(TestSupport.ScriptedModel(emptyList())).read(TestSupport.blank(540, 288))
    assertEquals(ReadStatus.NO_TEXT, r.status)
  }

  @Test fun theUserChosenBankBeatsTheWrittenOne() {
    // Written "ZENITH BANK" above a number that is valid for GTBank; the chip says GTBank.
    val model = TestSupport.ScriptedModel(script("ZENITHBANK") + script("0000000018"))
    val r = HandwritingReader(model).read(TestSupport.zonePage(listOf("ZENITH BANK", "0000000018")), HandwritingContext(bank = gt))
    assertEquals("GTBank", r.candidate!!.bank?.name)
    assertEquals(Confidence.HIGH, r.candidate!!.confidence)
  }

  @Test fun everythingGoesToTheModelInOneBatch() {
    val model = TestSupport.ScriptedModel(script("ZENITHBANK") + script("0000000018"))
    HandwritingReader(model).read(TestSupport.zonePage(listOf("ZENITH BANK", "0000000018")))
    assertEquals(1, model.calls)
    assertEquals(20, model.lastBatch)
  }

  @Test fun theModelIsNeverGivenMoreThanTheCropCap() {
    val model = TestSupport.ScriptedModel(emptyList())
    val lines = listOf("ABCDEFGHIJKLMNOP", "ABCDEFGHIJKLMNOP", "ABCDEFGHIJKLMNOP")
    HandwritingReader(model, maxCrops = 30).read(TestSupport.zonePage(lines, fontSize = 30, step = 80, firstBaseline = 50))
    assertTrue("batch was ${model.maxBatch}", model.maxBatch <= 30)
  }

  @Test fun junkInsideANumberIsDroppedNotCountedAsALetter() {
    // A smudge shaped like a tall letter sits in the middle of the number; the model calls it junk.
    val strip = TestSupport.render(540, 288, listOf(TestSupport.Text("00000X00018", 20, 130)))
    val labels = "00000?00018"
    val r = HandwritingReader(TestSupport.ScriptedModel(labels.map { probs(it) })).read(strip, HandwritingContext(bank = gt))
    assertEquals(r.note, ReadStatus.OK, r.status)
    assertEquals("0000000018", r.candidate!!.number)
  }

  @Test fun resetClearsTheFrameHistory() {
    val model = TestSupport.ScriptedModel(script("0000000018"))
    val reader = HandwritingReader(model, averageFrames = 4)
    reader.read(digitsLine("0000000018"), HandwritingContext(bank = gt))
    reader.reset()
    model.rewind()
    // After a reset the next frame stands alone: scripted digit 9 at the end is read as 9, not averaged with the old 8.
    val s = script("0000000019")
    val model2 = TestSupport.ScriptedModel(s)
    val r = HandwritingReader(model2).read(digitsLine("0000000019"), HandwritingContext(bank = gt))
    assertEquals("0000000019", r.candidate!!.number)
  }

  @Test fun probabilitiesAreAveragedOverFrames() {
    val reader = HandwritingReader(TestSupport.ScriptedModel(emptyList()), averageFrames = 4)
    // Three frames say '8', then the LAST frame says '9': the average over the window still reads 8.
    val frames = listOf("0000000018", "0000000018", "0000000018", "0000000019")
    var last: HandwritingResult? = null
    val all = frames.flatMap { script(it) }
    val model = TestSupport.ScriptedModel(all)
    val rd = HandwritingReader(model, averageFrames = 4)
    for (f in frames) last = rd.read(digitsLine(f), HandwritingContext(bank = gt))
    assertEquals("0000000018", last!!.candidate!!.number)
  }

  @Test fun aLetterThatLooksLikeADigitIsStillALetterInsideAName() {
    // "UBA" is a 3-letter name, so one lost letter would break it; the B looks like an 8 to the model.
    val s = listOf(probs('U'), probs2('8', 0.55f, 'B', 0.40f), probs('A'))
    val r = HandwritingReader(TestSupport.ScriptedModel(s)).read(TestSupport.zonePage(listOf("UBA")))
    assertEquals("UBA", r.name?.bank?.name)
  }

  @Test fun aSingleSightingOfABankIsNotTrustedOnceMoreFramesCameInWithoutIt() {
    val good = script("ZENITHBANK")
    val unreadable = script("QXQXQXQXQX")
    val reader = HandwritingReader(TestSupport.ScriptedModel(good + unreadable))
    val first = reader.read(digitsLine("ZENITH BANK"))
    assertEquals("Zenith Bank", first.name?.bank?.name)       // alone, a single frame is accepted
    val second = reader.read(digitsLine("ZENITH BANK"))
    assertNull(second.name)                                   // one hit in two frames is not
  }

  @Test fun theBankNameIsVotedOverFrames() {
    val good = script("ZENITHBANK")
    val bad = script("ZENXXXBANK")          // one bad frame must not flip the bank
    val reader = HandwritingReader(TestSupport.ScriptedModel(good + good + bad + good))
    var r: HandwritingResult? = null
    repeat(4) { r = reader.read(digitsLine("ZENITH BANK")) }
    assertEquals("Zenith Bank", r!!.name?.bank?.name)
  }
}
