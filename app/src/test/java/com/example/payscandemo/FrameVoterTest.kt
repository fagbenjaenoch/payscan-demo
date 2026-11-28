package com.example.payscandemo

import org.junit.Assert.*
import org.junit.Test

class FrameVoterTest {
  private val access = BankDirectory.banks.first { it.code == "044" }
  private fun high(n: String) = NubanCandidate(n, Kind.BANK_NUBAN, Confidence.HIGH, bank = access)
  private fun low(n: String)  = NubanCandidate(n, Kind.BANK_NUBAN, Confidence.LOW,  bank = access)

  @Test fun `emits HIGH after two frames`() {
    val v = FrameVoter()
    assertTrue(v.submit(listOf(high("0123456789"))).isEmpty())
    val out = v.submit(listOf(high("0123456789")))
    assertEquals(1, out.size)
    assertEquals(Confidence.HIGH, out[0].confidence)
  }

  @Test fun `HIGH is not downgraded by a later LOW sighting of the same number`() {
    val v = FrameVoter()
    repeat(2) { v.submit(listOf(high("0123456789"))) }      // now HIGH, emitted
    val out = v.submit(listOf(low("0123456789")))           // bank name scrolled off
    assertEquals(1, out.size)
    assertEquals(Confidence.HIGH, out[0].confidence)         // FAILS with current code
  }

  @Test fun `number ages out after window frames of absence`() {
    val v = FrameVoter(window = 6)
    repeat(2) { v.submit(listOf(high("0123456789"))) }
    repeat(6) { v.submit(emptyList()) }
    assertTrue(v.submit(emptyList()).isEmpty())
  }

  @Test fun `two HIGH numbers, oldest wins`() {
    val v = FrameVoter()
    repeat(2) { v.submit(listOf(high("1111111111"), high("2222222222"))) }
    // filter() takes .firstOrNull() of the sorted-by-ordinal list; both HIGH, so first-inserted wins
    val out = v.submit(listOf(high("1111111111"), high("2222222222")))
    assertEquals("1111111111", out[0].number)
  }
}