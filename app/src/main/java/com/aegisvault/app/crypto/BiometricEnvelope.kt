package com.aegisvault.app.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException

/**
 * Binary envelope stored in `vault/biometric`.
 *
 * Encrypts only the 32-byte VMK using a dedicated hardware-backed Android Keystore AES-256-GCM key
 * bound to `AUTH_BIOMETRIC_STRONG`. Never contains a passphrase or recovery secret, and is never
 * included in `vault/header` or `.aegisbackup` archives.
 */
class BiometricEnvelope(
  val formatVersion: Int = CryptoConstants.FORMAT_VERSION,
  vaultId: ByteArray,
  val securityMode: SecurityMode = SecurityMode.STANDARD,
  iv: ByteArray,
  ciphertext: ByteArray,
) {
  val vaultId: ByteArray = vaultId.copyOf()
  val iv: ByteArray = iv.copyOf()
  val ciphertext: ByteArray = ciphertext.copyOf()

  fun encode(): ByteArray {
    require(formatVersion == CryptoConstants.FORMAT_VERSION) { "Unsupported format version." }
    require(vaultId.size == CryptoConstants.VAULT_ID_SIZE_BYTES) { "Invalid vault ID length." }
    require(securityMode == SecurityMode.STANDARD) { "Biometric unlock supports Standard mode only." }
    require(iv.size == CryptoConstants.BIOMETRIC_GCM_IV_SIZE_BYTES) { "Invalid GCM IV length." }
    require(ciphertext.size == CryptoConstants.VMK_SIZE_BYTES + CryptoConstants.BIOMETRIC_GCM_TAG_BYTES) {
      "Invalid biometric ciphertext length."
    }

    val baos = ByteArrayOutputStream()
    DataOutputStream(baos).use { out ->
      out.write(CryptoConstants.BIOMETRIC_ENVELOPE_MAGIC)
      out.writeInt(formatVersion)
      out.writeInt(vaultId.size)
      out.write(vaultId)
      out.writeByte(securityMode.wireValue.toInt())
      out.writeInt(iv.size)
      out.write(iv)
      out.writeInt(ciphertext.size)
      out.write(ciphertext)
    }
    return baos.toByteArray()
  }

  companion object {
    const val EXPECTED_CIPHERTEXT_SIZE_BYTES: Int =
      CryptoConstants.VMK_SIZE_BYTES + CryptoConstants.BIOMETRIC_GCM_TAG_BYTES

    fun decode(encoded: ByteArray): CryptoResult<BiometricEnvelope> {
      if (encoded.isEmpty() || encoded.size > CryptoConstants.MAX_BIOMETRIC_ENVELOPE_FILE_BYTES) {
        return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
      return try {
        val stream = ByteArrayInputStream(encoded)
        DataInputStream(stream).use { input ->
          val magic = ByteArray(CryptoConstants.BIOMETRIC_ENVELOPE_MAGIC.size)
          input.readFully(magic)
          if (!magic.contentEquals(CryptoConstants.BIOMETRIC_ENVELOPE_MAGIC)) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val formatVersion = input.readInt()
          if (formatVersion != CryptoConstants.FORMAT_VERSION) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val vaultIdLen = input.readInt()
          if (vaultIdLen != CryptoConstants.VAULT_ID_SIZE_BYTES) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val vaultId = ByteArray(vaultIdLen)
          input.readFully(vaultId)

          val mode = SecurityMode.fromWireValue(input.readByte())
          if (mode != SecurityMode.STANDARD) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val ivLen = input.readInt()
          if (ivLen != CryptoConstants.BIOMETRIC_GCM_IV_SIZE_BYTES) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val iv = ByteArray(ivLen)
          input.readFully(iv)

          val ciphertextLen = input.readInt()
          if (ciphertextLen != EXPECTED_CIPHERTEXT_SIZE_BYTES ||
            ciphertextLen > CryptoConstants.MAX_BIOMETRIC_CIPHERTEXT_BYTES
          ) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val ciphertext = ByteArray(ciphertextLen)
          input.readFully(ciphertext)

          // Fail closed on any trailing bytes.
          if (stream.available() != 0) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          CryptoResult.Success(
            BiometricEnvelope(
              formatVersion = formatVersion,
              vaultId = vaultId,
              securityMode = mode,
              iv = iv,
              ciphertext = ciphertext,
            ),
          )
        }
      } catch (_: EOFException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IOException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      } catch (_: IllegalArgumentException) {
        CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
    }
  }
}
