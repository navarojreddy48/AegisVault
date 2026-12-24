package com.aegisvault.app.crypto

import java.security.MessageDigest

/**
 * Incremental SHA-256 digester living inside the crypto package so integrity hashing stays
 * encapsulated alongside all other cryptographic primitives.
 */
class Sha256Hasher {
  private val digest: MessageDigest = MessageDigest.getInstance("SHA-256")

  fun update(buffer: ByteArray, offset: Int = 0, length: Int = buffer.size - offset) {
    if (length > 0) {
      digest.update(buffer, offset, length)
    }
  }

  fun finish(): ByteArray = digest.digest()

  fun reset() {
    digest.reset()
  }

  companion object {
    fun hash(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
  }
}
