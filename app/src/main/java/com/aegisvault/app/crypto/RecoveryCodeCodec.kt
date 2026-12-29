package com.aegisvault.app.crypto

import java.security.MessageDigest

/**
 * Crockford Base32 recovery code codec.
 *
 * Format: 20 random bytes -> 32 Base32 data characters + 4 checksum characters derived from
 * the first 20 bits of SHA-256 over the 20 secret bytes (36 total chars, displayed as 9x4 groups).
 */
internal object RecoveryCodeCodec {
  private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
  private val DECODE_MAP = IntArray(128) { -1 }.apply {
    for (i in ALPHABET.indices) {
      this[ALPHABET[i].code] = i
    }
    // Crockford Base32 ambiguity mappings on input
    this['I'.code] = 1
    this['L'.code] = 1
    this['O'.code] = 0
  }

  fun encodeFromSecret(secretBytes: ByteArray): CharArray {
    if (secretBytes.size != CryptoConstants.RECOVERY_SECRET_SIZE_BYTES) {
      throw IllegalArgumentException("Recovery secret must be 20 bytes.")
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(secretBytes)
    val result = CharArray(CryptoConstants.RECOVERY_TOTAL_CHARS)
    return try {
      encodeBits(secretBytes, 160, result, 0, CryptoConstants.RECOVERY_DATA_CHARS)
      val checksumBytes = byteArrayOf(digest[0], digest[1], (digest[2].toInt() and 0xF0).toByte())
      try {
        encodeBits(checksumBytes, 20, result, CryptoConstants.RECOVERY_DATA_CHARS, CryptoConstants.RECOVERY_CHECKSUM_CHARS)
      } finally {
        MemoryWipe.zero(checksumBytes)
      }
      result
    } finally {
      MemoryWipe.zero(digest)
    }
  }

  fun decodeAndVerify(input: CharArray): CryptoResult<ByteArray> {
    val normalized = normalizeToChars(input)
      ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)

    val secret = ByteArray(CryptoConstants.RECOVERY_SECRET_SIZE_BYTES)
    val checksumDecoded = ByteArray(3)
    var digest: ByteArray? = null
    return try {
      if (normalized.size != CryptoConstants.RECOVERY_TOTAL_CHARS) {
        return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
      decodeBits(normalized, 0, CryptoConstants.RECOVERY_DATA_CHARS, secret, 160)
      decodeBits(normalized, CryptoConstants.RECOVERY_DATA_CHARS, CryptoConstants.RECOVERY_CHECKSUM_CHARS, checksumDecoded, 20)

      digest = MessageDigest.getInstance("SHA-256").digest(secret)
      val expectedChecksum = byteArrayOf(
        digest[0],
        digest[1],
        (digest[2].toInt() and 0xF0).toByte(),
      )
      val matches = try {
        MessageDigest.isEqual(checksumDecoded, expectedChecksum)
      } finally {
        MemoryWipe.zero(expectedChecksum)
      }

      if (!matches) {
        MemoryWipe.zero(secret)
        return CryptoResult.Failure(CryptoErrorReason.INTEGRITY_CHECK_FAILED)
      }
      CryptoResult.Success(secret)
    } catch (_: IllegalArgumentException) {
      MemoryWipe.zero(secret)
      CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
    } finally {
      MemoryWipe.zero(normalized)
      MemoryWipe.zero(checksumDecoded)
      MemoryWipe.zero(digest)
    }
  }

  fun formatGroups(codeChars: CharArray): List<String> {
    val normalized = normalizeToChars(codeChars)
      ?: throw IllegalArgumentException("Invalid recovery code characters.")
    return try {
      if (normalized.size != CryptoConstants.RECOVERY_TOTAL_CHARS) {
        throw IllegalArgumentException("Recovery code must be 36 characters.")
      }
      List(CryptoConstants.RECOVERY_GROUP_COUNT) { index ->
        val start = index * CryptoConstants.RECOVERY_GROUP_SIZE
        String(normalized, start, CryptoConstants.RECOVERY_GROUP_SIZE)
      }
    } finally {
      MemoryWipe.zero(normalized)
    }
  }

  fun normalizeGroupInput(groupInput: CharArray): CharArray? {
    val buf = CharArray(groupInput.size)
    var count = 0
    for (ch in groupInput) {
      if (ch == ' ' || ch == '-' || ch == '\t' || ch == '\n' || ch == '\r') continue
      val upper = ch.uppercaseChar()
      if (upper.code >= 128 || DECODE_MAP[upper.code] == -1) {
        MemoryWipe.zero(buf)
        return null
      }
      val canonical = ALPHABET[DECODE_MAP[upper.code]]
      buf[count++] = canonical
    }
    return buf.copyOf(count).also { MemoryWipe.zero(buf) }
  }

  private fun normalizeToChars(input: CharArray): CharArray? {
    return normalizeGroupInput(input)
  }

  internal fun encodeBits(
    source: ByteArray,
    bitCount: Int,
    dest: CharArray,
    destOffset: Int,
    charCount: Int,
  ) {
    var bitIndex = 0
    for (i in 0 until charCount) {
      var value = 0
      for (b in 0 until 5) {
        value = value shl 1
        if (bitIndex < bitCount) {
          val byteIdx = bitIndex ushr 3
          val bitInByte = 7 - (bitIndex and 7)
          value = value or ((source[byteIdx].toInt() ushr bitInByte) and 1)
        }
        bitIndex++
      }
      dest[destOffset + i] = ALPHABET[value]
    }
  }

  internal fun decodeBits(
    source: CharArray,
    srcOffset: Int,
    charCount: Int,
    dest: ByteArray,
    bitCount: Int,
  ) {
    var bitIndex = 0
    for (i in 0 until charCount) {
      val ch = source[srcOffset + i]
      val value = if (ch.code < 128) DECODE_MAP[ch.code] else -1
      if (value < 0) {
        throw IllegalArgumentException("Invalid Base32 character.")
      }
      for (b in 4 downTo 0) {
        if (bitIndex < bitCount) {
          val bit = (value ushr b) and 1
          val byteIdx = bitIndex ushr 3
          val bitInByte = 7 - (bitIndex and 7)
          if (bit == 1) {
            dest[byteIdx] = (dest[byteIdx].toInt() or (1 shl bitInByte)).toByte()
          }
        }
        bitIndex++
      }
    }
  }
}
