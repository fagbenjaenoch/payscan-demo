package com.fagbenjaenoch.payscandemo

/*
 * Reading a STILL photo (capture mode).
 * Printed: ML Kit does the recognising (in the Android layer); [StillPrinted] picks the best number from its lines.
 */

object StillPrinted {
  /** Best account number among the OCR lines of one photo: checksum-verified first, then the rest. */
  fun pick(lines: List<String>): NubanCandidate? =
    NubanExtractor.extractFromLines(lines).map { it.candidate }.minByOrNull { it.confidence.ordinal }
}
