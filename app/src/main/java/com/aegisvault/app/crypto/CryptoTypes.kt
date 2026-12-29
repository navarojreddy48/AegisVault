package com.aegisvault.app.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException

enum class SecurityMode(val wireValue: Byte, val adLabel: String) {
  STANDARD(0x01, "standard"),
  PASSPHRASE_ONLY(0x02, "passphrase_only"),
  HARDWARE_BOUND(0x03, "hardware_bound");

  companion object {
    fun fromWireValue(value: Byte): SecurityMode? = entries.firstOrNull { it.wireValue == value }
  }
}

enum class AdPurpose(val adLabel: String) {
  VMK_ENVELOPE("vmk-envelope"),
  RECOVERY_ENVELOPE("recovery-envelope"),
  DEK_WRAP("dek-wrap"),
  FILE_STREAM("file-stream"),
  INDEX("index"),
  BACKUP_MANIFEST("backup-manifest"),
  SMALL_DATA("small-data"),
  BIOMETRIC_ENVELOPE("biometric-envelope"),
  FORTRESS_ENVELOPE("fortress-envelope"),
  USAGE("usage"),
  THUMBNAIL("thumbnail"),
  SNAP_KEY("snap-key"),
}

enum class CryptoErrorReason {
  INVALID_PARAMETERS,
  AUTHENTICATION_FAILED,
  MALFORMED_FORMAT,
  INTEGRITY_CHECK_FAILED,
  CRYPTO_FAILURE,
  NEWER_VERSION,
}

sealed class CryptoResult<out T> {
  data class Success<T>(val value: T) : CryptoResult<T>()
  data class Failure(val reason: CryptoErrorReason) : CryptoResult<Nothing>()
}

class Argon2Parameters(
  val memoryKiB: Int,
  val iterations: Int,
  val parallelism: Int,
  salt: ByteArray,
  val version: Int = CryptoConstants.ARGON2_VERSION_13,
) {
  val salt: ByteArray = salt.copyOf()

  fun isWithinVaultBounds(): Boolean {
    return version == CryptoConstants.ARGON2_VERSION_13 &&
      memoryKiB in CryptoConstants.ARGON2_MIN_MEMORY_KIB..CryptoConstants.ARGON2_MAX_MEMORY_KIB &&
      iterations in CryptoConstants.ARGON2_MIN_ITERATIONS..CryptoConstants.ARGON2_MAX_ITERATIONS &&
      parallelism in CryptoConstants.ARGON2_MIN_PARALLELISM..CryptoConstants.ARGON2_MAX_PARALLELISM &&
      salt.size == CryptoConstants.ARGON2_SALT_SIZE_BYTES
  }

  fun requireValidVaultBounds() {
    if (!isWithinVaultBounds()) {
      throw IllegalArgumentException("Argon2 parameters are outside allowed vault limits.")
    }
  }

  fun copySalt(): ByteArray = salt.copyOf()

  fun wipeSalt() {
    MemoryWipe.zero(salt)
  }

  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is Argon2Parameters) return false
    return memoryKiB == other.memoryKiB &&
      iterations == other.iterations &&
      parallelism == other.parallelism &&
      version == other.version &&
      salt.contentEquals(other.salt)
  }

  override fun hashCode(): Int {
    var result = memoryKiB
    result = 31 * result + iterations
    result = 31 * result + parallelism
    result = 31 * result + version
    result = 31 * result + salt.contentHashCode()
    return result
  }
}

class AssociatedDataContext(
  val formatVersion: Int = CryptoConstants.FORMAT_VERSION,
  val purpose: AdPurpose,
  vaultId: ByteArray,
  val securityMode: SecurityMode,
  objectId: ByteArray = ByteArray(0),
  val argon2Parameters: Argon2Parameters? = null,
) {
  val vaultId: ByteArray = vaultId.copyOf()
  val objectId: ByteArray = objectId.copyOf()
}

/**
 * Holds HKDF-derived vault subkeys in ByteArrays. Call [close] (e.g., via Kotlin `use`)
 * when finished. Zeroing is best effort on the JVM.
 */
class DerivedVaultKeys(
  val indexKey: ByteArray,
  val dekWrapKey: ByteArray,
  val backupManifestKey: ByteArray,
) : Closeable {
  override fun close() {
    MemoryWipe.zero(indexKey, dekWrapKey, backupManifestKey)
  }
}

class PassphraseEnvelope(
  val formatVersion: Int,
  vaultId: ByteArray,
  val securityMode: SecurityMode,
  val argon2Parameters: Argon2Parameters,
  ciphertext: ByteArray,
) {
  val vaultId: ByteArray = vaultId.copyOf()
  val ciphertext: ByteArray = ciphertext.copyOf()

  fun encode(): ByteArray {
    val baos = ByteArrayOutputStream()
    DataOutputStream(baos).use { out ->
      out.write(CryptoConstants.ENVELOPE_MAGIC)
      out.writeInt(formatVersion)
      out.writeInt(vaultId.size)
      out.write(vaultId)
      out.writeByte(securityMode.wireValue.toInt())
      out.writeInt(argon2Parameters.version)
      out.writeInt(argon2Parameters.memoryKiB)
      out.writeInt(argon2Parameters.iterations)
      out.writeInt(argon2Parameters.parallelism)
      out.writeInt(argon2Parameters.salt.size)
      out.write(argon2Parameters.salt)
      out.writeInt(ciphertext.size)
      out.write(ciphertext)
    }
    return baos.toByteArray()
  }

  companion object {
    fun decode(encoded: ByteArray): CryptoResult<PassphraseEnvelope> {
      return try {
        val stream = ByteArrayInputStream(encoded)
        DataInputStream(stream).use { input ->
          val magic = ByteArray(CryptoConstants.ENVELOPE_MAGIC.size)
          input.readFully(magic)
          if (!magic.contentEquals(CryptoConstants.ENVELOPE_MAGIC)) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val formatVersion = input.readInt()
          if (formatVersion != CryptoConstants.FORMAT_VERSION) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val vaultIdLen = input.readInt()
          if (vaultIdLen <= 0 || vaultIdLen > CryptoConstants.MAX_VAULT_ID_BYTES) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val vaultId = ByteArray(vaultIdLen)
          input.readFully(vaultId)

          val mode = SecurityMode.fromWireValue(input.readByte())
            ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)

          val argon2Version = input.readInt()
          val memoryKiB = input.readInt()
          val iterations = input.readInt()
          val parallelism = input.readInt()
          val saltLen = input.readInt()
          if (saltLen != CryptoConstants.ARGON2_SALT_SIZE_BYTES) {
            return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
          }
          val salt = ByteArray(saltLen)
          input.readFully(salt)

          val params = Argon2Parameters(
            memoryKiB = memoryKiB,
            iterations = iterations,
            parallelism = parallelism,
            salt = salt,
            version = argon2Version,
          )
          if (!params.isWithinVaultBounds()) {
            params.wipeSalt()
            return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
          }

          val ciphertextLen = input.readInt()
          if (ciphertextLen <= 0 || ciphertextLen > CryptoConstants.MAX_ENVELOPE_CIPHERTEXT_BYTES) {
            params.wipeSalt()
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val ciphertext = ByteArray(ciphertextLen)
          input.readFully(ciphertext)

          // Fail closed on any trailing data
          if (stream.available() != 0) {
            params.wipeSalt()
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          CryptoResult.Success(
            PassphraseEnvelope(
              formatVersion = formatVersion,
              vaultId = vaultId,
              securityMode = mode,
              argon2Parameters = params,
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

class RecoveryEnvelope(
  val formatVersion: Int,
  vaultId: ByteArray,
  val securityMode: SecurityMode,
  ciphertext: ByteArray,
) {
  val vaultId: ByteArray = vaultId.copyOf()
  val ciphertext: ByteArray = ciphertext.copyOf()

  fun encode(): ByteArray {
    val baos = ByteArrayOutputStream()
    DataOutputStream(baos).use { out ->
      out.write(CryptoConstants.RECOVERY_ENVELOPE_MAGIC)
      out.writeInt(formatVersion)
      out.writeInt(vaultId.size)
      out.write(vaultId)
      out.writeByte(securityMode.wireValue.toInt())
      out.writeInt(ciphertext.size)
      out.write(ciphertext)
    }
    return baos.toByteArray()
  }

  companion object {
    fun decode(encoded: ByteArray): CryptoResult<RecoveryEnvelope> {
      return try {
        val stream = ByteArrayInputStream(encoded)
        DataInputStream(stream).use { input ->
          val magic = ByteArray(CryptoConstants.RECOVERY_ENVELOPE_MAGIC.size)
          input.readFully(magic)
          if (!magic.contentEquals(CryptoConstants.RECOVERY_ENVELOPE_MAGIC)) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val formatVersion = input.readInt()
          if (formatVersion != CryptoConstants.FORMAT_VERSION) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val vaultIdLen = input.readInt()
          if (vaultIdLen <= 0 || vaultIdLen > CryptoConstants.MAX_VAULT_ID_BYTES) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val vaultId = ByteArray(vaultIdLen)
          input.readFully(vaultId)

          val mode = SecurityMode.fromWireValue(input.readByte())
            ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)

          val ciphertextLen = input.readInt()
          if (ciphertextLen <= 0 || ciphertextLen > CryptoConstants.MAX_ENVELOPE_CIPHERTEXT_BYTES) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val ciphertext = ByteArray(ciphertextLen)
          input.readFully(ciphertext)

          if (stream.available() != 0) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          CryptoResult.Success(
            RecoveryEnvelope(
              formatVersion = formatVersion,
              vaultId = vaultId,
              securityMode = mode,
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
