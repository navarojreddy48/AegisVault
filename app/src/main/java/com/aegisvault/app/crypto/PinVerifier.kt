package com.aegisvault.app.crypto

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Salted Argon2id check value for the 4-digit code that shows a hidden Fortress in the app.
 *
 * This is NOT an encryption key and protects no data: 10,000 codes can be tried quickly by anyone
 * who copies the file. Opening Fortress always needs its own passphrase and hardware key.
 */
object PinVerifier {
  const val PIN_LENGTH = 4
  const val SALT_BYTES = 16
  const val HASH_BYTES = 32

  fun isPinFormat(value: CharSequence): Boolean =
    value.length == PIN_LENGTH && value.all { it in '0'..'9' }

  fun newSalt(): ByteArray = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }

  fun hash(pin: CharArray, salt: ByteArray): ByteArray {
    val input = ByteArray(pin.size) { pin[it].code.toByte() }
    try {
      return Argon2Primitive.hash(
        password = input,
        salt = salt,
        memoryKiB = 64 * 1024,
        iterations = 3,
        parallelism = 1,
        outputLength = HASH_BYTES,
      )
    } finally {
      MemoryWipe.zero(input)
    }
  }

  fun matches(pin: CharArray, salt: ByteArray, expected: ByteArray): Boolean {
    val actual = hash(pin, salt)
    return try {
      MessageDigest.isEqual(actual, expected)
    } finally {
      MemoryWipe.zero(actual)
    }
  }
}
