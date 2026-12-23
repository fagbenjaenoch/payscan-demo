package com.fagbenjaenoch.payscandemo

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on a device or emulator against the REAL nuban_digits.tflite in assets.
 * NOT RUN YET: it needs a device, so these were written but never executed. Run them once after every retrain.
 */
@RunWith(AndroidJUnit4::class)
class ModelContractTest {
  private lateinit var model: LiteRtDigitModel

  @Before fun load() { model = LiteRtDigitModel(InstrumentationRegistry.getInstrumentation().targetContext) }
  @After fun close() { model.close() }

  private fun blankCrop() = FloatArray(32 * 32)
  private fun barCrop() = FloatArray(32 * 32).also { for (y in 4 until 28) for (x in 14 until 18) it[y * 32 + x] = 1f }   // a "1"

  @Test fun givesThirtySevenProbabilitiesPerCrop() {
    val out = model.predict(listOf(blankCrop(), barCrop(), barCrop()))
    assertEquals(3, out.size)
    for (p in out) {
      assertEquals(CharClasses.COUNT, p.size)
      assertTrue(p.all { it in 0f..1f })
      assertEquals(1f, p.sum(), 0.01f)
    }
  }

  @Test fun sameInputGivesTheSameAnswer() {
    val a = model.predict(listOf(barCrop()))[0]
    val b = model.predict(listOf(barCrop()))[0]
    assertArrayEquals(a, b, 1e-6f)
  }

  @Test fun aVerticalBarIsAOneOrAnI() {
    val p = model.predict(listOf(barCrop()))[0]
    val best = p.indices.maxByOrNull { p[it] }!!
    assertTrue("class $best", best == 1 || best == CharClasses.LETTER_BASE + ('I' - 'A') || best == CharClasses.LETTER_BASE + ('L' - 'A'))
  }

  @Test fun anEmptyCropIsJunk() {
    // Junk is the LAST class (index 36). If your training data has no blank crops this may need loosening.
    val p = model.predict(listOf(blankCrop()))[0]
    assertTrue("junk=${p[CharClasses.JUNK]}", p[CharClasses.JUNK] > 0.5f)
  }
}
