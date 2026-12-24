package com.aegisvault.app.crypto

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

/**
 * Single canonical associated data (AAD) encoder.
 *
 * Encodes every field with a 4-byte big-endian length prefix to prevent boundary ambiguity
 * (never plain string concatenation).
 */
object AssociatedDataBuilder {

  fun build(context: AssociatedDataContext): ByteArray {
    if (context.formatVersion != CryptoConstants.FORMAT_VERSION) {
      throw IllegalArgumentException("Unsupported format version.")
    }
    if (context.vaultId.isEmpty()) {
      throw IllegalArgumentException("Vault ID must not be empty.")
    }
    if (context.purpose == AdPurpose.VMK_ENVELOPE && context.argon2Parameters == null) {
      throw IllegalArgumentException("Passphrase envelope AD requires Argon2 parameters.")
    }
    context.argon2Parameters?.requireValidVaultBounds()

    val baos = ByteArrayOutputStream(160)
    DataOutputStream(baos).use { out ->
      writeField(out, CryptoConstants.AD_DOMAIN.toByteArray(Charsets.UTF_8))
      writeField(out, intToBigEndian(context.formatVersion))
      writeField(out, context.purpose.adLabel.toByteArray(Charsets.UTF_8))
      writeField(out, context.vaultId)
      writeField(out, context.securityMode.adLabel.toByteArray(Charsets.UTF_8))
      writeField(out, context.objectId)

      val argon2 = context.argon2Parameters
      if (argon2 == null) {
        writeField(out, byteArrayOf(0x00))
      } else {
        writeField(out, byteArrayOf(0x01))
        writeField(out, intToBigEndian(argon2.version))
        writeField(out, intToBigEndian(argon2.memoryKiB))
        writeField(out, intToBigEndian(argon2.iterations))
        writeField(out, intToBigEndian(argon2.parallelism))
        writeField(out, argon2.salt)
      }
    }
    return baos.toByteArray()
  }

  private fun writeField(out: DataOutputStream, bytes: ByteArray) {
    out.writeInt(bytes.size)
    out.write(bytes)
  }

  private fun intToBigEndian(value: Int): ByteArray {
    return ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array()
  }
}
