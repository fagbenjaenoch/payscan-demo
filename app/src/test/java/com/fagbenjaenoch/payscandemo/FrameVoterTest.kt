package com.fagbenjaenoch.payscandemo

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FrameVoterTest {
  private fun cand(n: String, c: Confidence) = NubanCandidate(n, Kind.BANK_NUBAN, c)

  @Test fun highConfidenceNeedsTwoFrames() {
    val v = FrameVoter()
    assertTrue(v.submit(listOf(cand("0000000018", Confidence.HIGH))).isEmpty())
    assertEquals("0000000018", v.submit(listOf(cand("0000000018", Confidence.HIGH))).single().number)
  }

  @Test fun otherConfidenceNeedsThreeFrames() {
    val v = FrameVoter()
    repeat(2) { assertTrue(v.submit(listOf(cand("8031234567", Confidence.MEDIUM))).isEmpty()) }
    assertEquals(1, v.submit(listOf(cand("8031234567", Confidence.MEDIUM))).size)
  }

  @Test fun numberAgesOutOfTheWindow() {
    val v = FrameVoter(window = 3)
    repeat(2) { v.submit(listOf(cand("0000000018", Confidence.HIGH))) }
    repeat(3) { v.submit(emptyList()) }          // empty frames must still be submitted
    assertTrue(v.submit(emptyList()).isEmpty())
  }

  @Test fun highSortsBeforeLower() {
    val v = FrameVoter()
    repeat(3) { v.submit(listOf(cand("8031234567", Confidence.MEDIUM), cand("0000000018", Confidence.HIGH))) }
    val out = v.submit(listOf(cand("8031234567", Confidence.MEDIUM), cand("0000000018", Confidence.HIGH)))
    assertEquals(Confidence.HIGH, out.first().confidence)
  }

  @Test fun bestConfidenceSeenIsKept() {
    val v = FrameVoter()
    v.submit(listOf(cand("0000000018", Confidence.LOW)))
    v.submit(listOf(cand("0000000018", Confidence.HIGH)))
    assertEquals(Confidence.HIGH, v.submit(listOf(cand("0000000018", Confidence.LOW))).single().confidence)
  }

  @Test fun resetForgetsEverything() {
    val v = FrameVoter()
    repeat(2) { v.submit(listOf(cand("0000000018", Confidence.HIGH))) }
    v.reset()
    assertTrue(v.submit(listOf(cand("0000000018", Confidence.HIGH))).isEmpty())
  }
}

class NubanFilterTest {
  @Test fun printedFramesConfirmAfterTwoMatches() {
    val f = NubanFilter()
    assertNull(f.filter("Zenith Bank\n" + TestSupport.validNuban("057", "123456789")))
    val c = f.filter("Zenith Bank\n" + TestSupport.validNuban("057", "123456789"))
    assertEquals(Confidence.HIGH, c?.confidence)
    assertEquals("Zenith Bank", c?.bank?.name)
  }

  @Test fun blankFramesAgeTheNumberOut() {
    val f = NubanFilter(window = 3)
    val text = "Zenith Bank\n" + TestSupport.validNuban("057", "123456789")
    f.filter(text); assertNotNull(f.filter(text))
    repeat(3) { f.filter("") }
    assertNull(f.filter(""))
  }

  @Test fun matchesBlockFindsTheConfirmedNumber() {
    val f = NubanFilter()
    val number = TestSupport.validNuban("057", "123456789")
    val c = NubanCandidate(number, Kind.BANK_NUBAN, Confidence.HIGH)
    assertTrue(f.matchesBlock("Acct $number", c))
    assertFalse(f.matchesBlock("Acct 1111111111", c))
  }

  @Test fun resetFromAnotherThreadWhileFilteringDoesNotCrash() {
    val f = NubanFilter()
    val text = "GTBank 0000000018"
    val pool = Executors.newFixedThreadPool(2)
    val done = CountDownLatch(2)
    var failure: Throwable? = null
    pool.execute { try { repeat(2000) { f.filter(text) } } catch (t: Throwable) { failure = t } finally { done.countDown() } }
    pool.execute { try { repeat(2000) { f.reset() } } catch (t: Throwable) { failure = t } finally { done.countDown() } }
    assertTrue(done.await(20, TimeUnit.SECONDS))
    pool.shutdownNow()
    assertNull(failure)
  }
}
