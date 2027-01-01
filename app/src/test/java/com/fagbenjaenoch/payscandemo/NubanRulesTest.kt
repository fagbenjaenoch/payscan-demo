package com.fagbenjaenoch.payscandemo

import org.junit.Assert.*
import org.junit.Test

class NubanValidatorTest {
  @Test fun knownGtbankNumberIsValid() {
    // 058 + 000000001 -> check digit 8 (worked example from the Nuban.kt header)
    assertEquals(8, NubanValidator.checkDigit("058", "000000001"))
    assertTrue(NubanValidator.isValid("058", "0000000018"))
  }

  @Test fun wrongCheckDigitFails() {
    assertFalse(NubanValidator.isValid("058", "0000000019"))
  }

  @Test fun wrongLengthAndNonDigitsAreRejected() {
    assertFalse(NubanValidator.isValid("058", "000000001"))
    assertFalse(NubanValidator.isValid("058", "00000000188"))
    assertFalse(NubanValidator.isValid("058", "00000000O8"))
    assertFalse(NubanValidator.isValid("58", "0000000018"))
  }

  @Test fun checkDigitIsAlwaysOneDigit() {
    for (serial in listOf("000000000", "123456789", "999999999", "500000001")) {
      val d = NubanValidator.checkDigit("044", serial)
      assertTrue("check digit $d out of range", d in 0..9)
    }
  }

  @Test fun banksPassingContainsTheRightBank() {
    val gt = BankDirectory.banks.first { it.code == "058" }
    assertTrue(NubanValidator.banksPassing("0000000018").contains(gt))
  }

  @Test fun singleDigitFixAnswersOnlyWhenItIsTheOneAndOnlyFix() {
    // Known case: 058 + 100000000 has check digit 8; a misread 8 -> 3 at the end is fixed back.
    assertEquals("1000000008", NubanValidator.singleDigitFix("058", "1000000003"))

    // In general the fixer is deliberately strict: a swap often leaves several valid candidates by luck and then it
    // refuses to guess (only a few percent of corrupted numbers get a fix). What it must never do is answer wrongly.
    var answered = 0
    for (n in 0 until 300) {
      val serial = (100000000 + n * 7919).toString().takeLast(9)
      val good = TestSupport.validNuban("058", serial)
      val pos = good.indexOfFirst { it == '3' || it == '8' }
      if (pos < 0) continue
      val bad = good.substring(0, pos) + (if (good[pos] == '3') '8' else '3') + good.substring(pos + 1)
      val fix = NubanValidator.singleDigitFix("058", bad) ?: continue
      assertEquals(good, fix); answered++
    }
    assertTrue(answered >= 1)
  }

  @Test fun singleDigitFixReturnsNullWhenNothingFixesIt() {
    assertNull(NubanValidator.singleDigitFix("058", "1111111111"))
  }
}

class WalletNumberTest {
  @Test fun mobilePrefixesAreAccepted() {
    for (p in listOf("70", "80", "81", "90", "91")) assertTrue(p, WalletNumber.isPhoneShaped(p + "12345678"))
  }

  @Test fun otherShapesAreRejected() {
    assertFalse(WalletNumber.isPhoneShaped("6012345678"))       // not a mobile prefix
    assertFalse(WalletNumber.isPhoneShaped("080312345678"))     // too long
    assertFalse(WalletNumber.isPhoneShaped("803123456"))        // too short
    assertFalse(WalletNumber.isPhoneShaped("80312345a7"))       // not digits
  }
}

class DirectoriesTest {
  @Test fun bankIsFoundByAliasCaseInsensitively() {
    assertEquals("Zenith Bank", BankDirectory.findIn("Pay to ZENITH account")?.name)
    assertEquals("GTBank", BankDirectory.findIn("gtb transfer")?.name)
  }

  @Test fun onlyWholeWordsMatch() {
    assertNull(BankDirectory.findIn("unitybank"))             // alias is "unity bank"
    assertNull(BankDirectory.findIn("zenithal"))
    assertNull(BankDirectory.findIn("subaru"))                // contains "uba" but not as a word
  }

  @Test fun twoBanksInOneTextGiveNothing() {
    assertNull(BankDirectory.findIn("zenith or wema"))
  }

  @Test fun fintechIsFound() {
    assertEquals("OPay", FintechDirectory.findIn("send to OPay")?.name)
    assertEquals("PalmPay", FintechDirectory.findIn("palm pay")?.name)
    assertNull(FintechDirectory.findIn("nothing here"))
  }

  @Test fun newBanksAndFintechsAreFound() {
    assertEquals("PremiumTrust Bank", BankDirectory.findIn("transfer to premium trust")?.name)
    assertEquals("Kuda MFB", BankDirectory.findIn("kuda bank deposit")?.name)
    assertEquals("Moniepoint MFB", BankDirectory.findIn("moniepoint mfb")?.name)
    assertEquals("Momo PSB", BankDirectory.findIn("mtn momo")?.name)
    assertEquals("PiggyVest", FintechDirectory.findIn("send to piggyvest")?.name)
  }

  @Test fun everyBankHasAThreeOrSixDigitCodeAndAnAlias() {
    for (b in BankDirectory.banks) {
      assertTrue(b.name, b.code.length == 3 || b.code.length == 6)
      assertTrue(b.name, b.aliases.isNotEmpty())
    }
    assertEquals("codes must be unique", BankDirectory.banks.size, BankDirectory.banks.map { it.code }.toSet().size)
  }
}

class NubanExtractorTest {
  private fun one(text: String) = NubanExtractor.extract(text).singleOrNull()

  @Test fun bankNameAndValidNumberIsHigh() {
    val c = one("GTBank 0000000018")!!
    assertEquals(Kind.BANK_NUBAN, c.kind); assertEquals(Confidence.HIGH, c.confidence)
    assertEquals("0000000018", c.number); assertEquals("GTBank", c.bank?.name)
  }

  @Test fun fintechWithPhoneShapedNumberIsWalletMedium() {
    val c = one("OPay 8031234567")!!
    assertEquals(Kind.WALLET, c.kind); assertEquals(Confidence.MEDIUM, c.confidence)
    assertEquals("OPay", c.fintech?.name)
  }

  @Test fun keywordPlusBareNumberIsWalletMedium() {
    val c = one("Account no: 8031234567")!!
    assertEquals(Kind.WALLET, c.kind); assertEquals(Confidence.MEDIUM, c.confidence)
  }

  @Test fun internationalPhoneFormWithKeywordIsLow() {
    val c = one("Account no: +234 803 123 4567")!!
    assertEquals("8031234567", c.number); assertEquals(Confidence.LOW, c.confidence)
  }

  @Test fun plainPhoneNumberIsDropped() {
    assertTrue(NubanExtractor.extract("Call 08031234567").isEmpty())
  }

  @Test fun lookalikeLettersAreRepaired() {
    // 'O' for 0 and 'l' for 1 inside an otherwise valid number.
    assertEquals("0000000018", one("GTBank 00000O00l8")!!.number)
    val zenith = TestSupport.validNuban("057", "123456789")
    assertEquals(zenith, one("Zenith " + zenith.replace('1', 'l'))!!.number)
  }

  @Test fun moreThanTwoLookalikeLettersIsNotANumber() {
    assertTrue(NubanExtractor.extract("GTBank OOOOOOOO18").isEmpty())
  }

  @Test fun separatorsAreIgnored() {
    assertEquals("0000000018", one("GTBank 0000 000 018")?.number)
    assertEquals("0000000018", one("GTBank 0000-000-018")?.number)
  }

  @Test fun tooFewDigitsCostNothingAndFindNothing() {
    assertTrue(NubanExtractor.extractFromLines(listOf("Hello world 1234567")).isEmpty())
    assertTrue(NubanExtractor.extractFromLines(emptyList()).isEmpty())
  }

  @Test fun repeatedDigitsAreRejected() {
    assertTrue(NubanExtractor.extract("account 0000000000").isEmpty())
    assertTrue(NubanExtractor.extract("account 1212121212").isEmpty())
  }

  @Test fun bankOnAnotherLineGivesContext() {
    val lines = listOf("Zenith Bank", "Emeka Okafor", TestSupport.validNuban("057", "123456789"))
    val m = NubanExtractor.extractFromLines(lines).single()
    assertEquals(2, m.lineIndex)
    assertEquals("Zenith Bank", m.candidate.bank?.name)
    assertEquals(Confidence.HIGH, m.candidate.confidence)
  }

  @Test fun wrongChecksumWithBankGivesLowWithFixAtMost() {
    val good = TestSupport.validNuban("058", "123456780")
    val bad = good.dropLast(1) + ((good.last() - '0' + 1) % 10)
    val c = one("GTBank $bad")
    // Either dropped (no keyword, no fix) or LOW; it must never come out HIGH.
    if (c != null) assertEquals(Confidence.LOW, c.confidence)
  }

  @Test fun containsNumberSurvivesSeparatorsAndLookalikes() {
    assertTrue(NubanExtractor.containsNumber("GTBank 0000 000 O18", "0000000018"))
    assertFalse(NubanExtractor.containsNumber("GTBank 0000000019", "0000000018"))
  }
}
