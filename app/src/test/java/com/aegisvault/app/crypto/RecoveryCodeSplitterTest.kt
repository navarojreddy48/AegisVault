package com.aegisvault.app.crypto

import com.aegisvault.app.crypto.RecoveryCodeSplitter.CombineResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryCodeSplitterTest {
  private val engine = DefaultCryptoEngine()

  private fun join(a: String, b: String) = RecoveryCodeSplitter.combine(a.toCharArray(), b.toCharArray())

  @Test
  fun anyTwoPartsGiveBackTheCode() {
    repeat(50) {
      val code = engine.generateRecoveryCode()
      val parts = checkNotNull(RecoveryCodeSplitter.split(code))
      assertEquals(3, parts.toSet().size)
      assertTrue(parts.all { it.length == RecoveryCodeSplitter.PART_CHARS })
      for (a in 0..2) for (b in 0..2) {
        val joined = join(parts[a], parts[b])
        if (a == b) assertEquals(CombineResult.SamePart, joined)
        else assertEquals(String(code), String((joined as CombineResult.Code).chars))
      }
    }
  }

  @Test
  fun typedPartsMayHaveSpacesAndLowerCase() {
    val code = engine.generateRecoveryCode()
    val parts = checkNotNull(RecoveryCodeSplitter.split(code))
    val typed = parts[2].lowercase().chunked(4).joinToString(" \n")
    assertEquals(String(code), String((join(typed, parts[0]) as CombineResult.Code).chars))
  }

  @Test
  fun everySingleWrongLetterIsNoticed() {
    val parts = checkNotNull(RecoveryCodeSplitter.split(engine.generateRecoveryCode()))
    for (i in parts[0].indices) {
      val wrong = parts[0].replaceRange(i, i + 1, if (parts[0][i] == '7') "8" else "7")
      assertEquals("letter $i", CombineResult.FirstInvalid, join(wrong, parts[1]))
      assertEquals("letter $i", CombineResult.SecondInvalid, join(parts[1], wrong))
    }
    assertEquals(CombineResult.FirstInvalid, join(parts[0].dropLast(1), parts[1]))
    assertEquals(CombineResult.FirstInvalid, join("", parts[1]))
  }

  @Test
  fun partsFromDifferentSplitsAreRefused() {
    val code = engine.generateRecoveryCode()
    val first = checkNotNull(RecoveryCodeSplitter.split(code))
    val second = checkNotNull(RecoveryCodeSplitter.split(code))
    assertTrue(first.none { it in second })
    assertEquals(CombineResult.DifferentSets, join(first[0], second[1]))
    assertNull(RecoveryCodeSplitter.split("NOT A CODE".toCharArray()))
  }
}
