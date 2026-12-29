package com.aegisvault.app.crypto

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Splits a recovery code into three parts, any two of which give it back (Shamir's scheme over
 * GF(256)). One part alone says nothing about the code. The app never stores the parts.
 *
 * A part is 30 bytes: number (1), random set ID (5), share (20), checksum (4), written as 48
 * Crockford Base32 characters.
 */
object RecoveryCodeSplitter {
  const val PART_COUNT = 3
  const val PART_CHARS = 48
  private const val SET_ID_SIZE = 5
  private const val DATA_START = 1 + SET_ID_SIZE
  private const val CHECK_START = DATA_START + CryptoConstants.RECOVERY_SECRET_SIZE_BYTES
  private const val PART_SIZE = CHECK_START + 4
  private const val PART_BITS = PART_SIZE * 8
  private val CHECK_LABEL = "AegisVault recovery part v1".toByteArray(Charsets.US_ASCII)

  sealed interface CombineResult {
    /** The ordinary 36-character recovery code. The caller wipes it. */
    class Code(val chars: CharArray) : CombineResult
    data object FirstInvalid : CombineResult
    data object SecondInvalid : CombineResult
    data object SamePart : CombineResult
    data object DifferentSets : CombineResult
  }

  /** Null if [recoveryCode] is not a valid recovery code. */
  fun split(recoveryCode: CharArray, random: SecureRandom = SecureRandom()): List<String>? {
    val secret = when (val decoded = RecoveryCodeCodec.decodeAndVerify(recoveryCode)) {
      is CryptoResult.Success -> decoded.value
      is CryptoResult.Failure -> return null
    }
    val slope = ByteArray(secret.size).also(random::nextBytes)
    val setId = ByteArray(SET_ID_SIZE).also(random::nextBytes)
    try {
      return List(PART_COUNT) { index ->
        val x = index + 1
        val part = ByteArray(PART_SIZE)
        part[0] = x.toByte()
        setId.copyInto(part, 1)
        for (i in secret.indices) {
          part[DATA_START + i] = (secret[i].toInt() xor multiply(slope[i].toInt() and 0xFF, x)).toByte()
        }
        checksum(part).copyInto(part, CHECK_START)
        val chars = CharArray(PART_CHARS)
        RecoveryCodeCodec.encodeBits(part, PART_BITS, chars, 0, PART_CHARS)
        MemoryWipe.zero(part)
        String(chars).also { MemoryWipe.zero(chars) }
      }
    } finally {
      MemoryWipe.zero(secret)
      MemoryWipe.zero(slope)
    }
  }

  fun combine(first: CharArray, second: CharArray): CombineResult {
    val a = decode(first) ?: return CombineResult.FirstInvalid
    val b = decode(second)
    val secret = ByteArray(CryptoConstants.RECOVERY_SECRET_SIZE_BYTES)
    try {
      if (b == null) return CombineResult.SecondInvalid
      if ((1..SET_ID_SIZE).any { a[it] != b[it] }) return CombineResult.DifferentSets
      val xa = a[0].toInt()
      val xb = b[0].toInt()
      if (xa == xb) return CombineResult.SamePart
      val inverse = invert(xa xor xb)
      for (i in secret.indices) {
        val ya = a[DATA_START + i].toInt() and 0xFF
        val yb = b[DATA_START + i].toInt() and 0xFF
        secret[i] = multiply(multiply(ya, xb) xor multiply(yb, xa), inverse).toByte()
      }
      return CombineResult.Code(RecoveryCodeCodec.encodeFromSecret(secret))
    } finally {
      MemoryWipe.zero(a)
      MemoryWipe.zero(b)
      MemoryWipe.zero(secret)
    }
  }

  private fun decode(input: CharArray): ByteArray? {
    val chars = RecoveryCodeCodec.normalizeGroupInput(input) ?: return null
    val part = ByteArray(PART_SIZE)
    try {
      if (chars.size != PART_CHARS) return null
      RecoveryCodeCodec.decodeBits(chars, 0, PART_CHARS, part, PART_BITS)
      val valid = part[0] in 1..PART_COUNT &&
        MessageDigest.isEqual(checksum(part), part.copyOfRange(CHECK_START, PART_SIZE))
      if (valid) return part
      MemoryWipe.zero(part)
      return null
    } finally {
      MemoryWipe.zero(chars)
    }
  }

  /** Catches typing mistakes. It covers one part only, so it reveals nothing about the code. */
  private fun checksum(part: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
    update(CHECK_LABEL)
    update(part, 0, CHECK_START)
    digest().copyOf(4)
  }

  /** Multiplication in GF(256) with the AES polynomial, without branching on secret values. */
  private fun multiply(a: Int, b: Int): Int {
    var x = a
    var result = 0
    for (bit in 0 until 8) {
      result = result xor (x and -((b shr bit) and 1))
      x = (x shl 1) xor (0x11B and -((x shr 7) and 1))
    }
    return result and 0xFF
  }

  private fun invert(value: Int): Int {
    // value^254 is the inverse in GF(256).
    var result = 1
    repeat(254) { result = multiply(result, value) }
    return result
  }
}
