package com.aegisvault.app.vault

import com.aegisvault.app.crypto.Argon2Parameters
import com.aegisvault.app.crypto.CryptoErrorReason
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.PassphraseEnvelope
import com.aegisvault.app.crypto.RecoveryEnvelope
import com.aegisvault.app.crypto.SecurityMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException

/**
 * Unencrypted metadata header for filesDir/vault/header.
 * Contains NO plaintext secrets, passphrases, or keys.
 */
class VaultHeader(
  val formatVersion: Int,
  vaultId: ByteArray,
  val securityMode: SecurityMode,
  val argon2Parameters: Argon2Parameters,
  val passphraseEnvelope: PassphraseEnvelope,
  val recoveryEnvelope: RecoveryEnvelope,
) {
  val vaultId: ByteArray = vaultId.copyOf()

  fun encode(): ByteArray {
    val passBytes = passphraseEnvelope.encode()
    val recBytes = recoveryEnvelope.encode()
    val baos = ByteArrayOutputStream()
    DataOutputStream(baos).use { out ->
      out.write(VaultConstants.HEADER_MAGIC)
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
      out.writeInt(passBytes.size)
      out.write(passBytes)
      out.writeInt(recBytes.size)
      out.write(recBytes)
    }
    return baos.toByteArray()
  }

  companion object {
    fun decode(bytes: ByteArray): CryptoResult<VaultHeader> {
      if (bytes.isEmpty() || bytes.size > VaultConstants.MAX_HEADER_FILE_BYTES) {
        return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
      }
      return try {
        val stream = ByteArrayInputStream(bytes)
        DataInputStream(stream).use { input ->
          val magic = ByteArray(VaultConstants.HEADER_MAGIC.size)
          input.readFully(magic)
          if (!magic.contentEquals(VaultConstants.HEADER_MAGIC)) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val formatVersion = input.readInt()
          if (formatVersion != VaultConstants.FORMAT_VERSION) {
            return CryptoResult.Failure(
              if (formatVersion in (VaultConstants.FORMAT_VERSION + 1)..99) {
                CryptoErrorReason.NEWER_VERSION
              } else {
                CryptoErrorReason.MALFORMED_FORMAT
              },
            )
          }

          val vaultIdLen = input.readInt()
          if (vaultIdLen != VaultConstants.VAULT_ID_BYTES) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val vaultId = ByteArray(vaultIdLen)
          input.readFully(vaultId)

          val securityMode = SecurityMode.fromWireValue(input.readByte())
            ?: return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          if (securityMode == SecurityMode.PASSPHRASE_ONLY) {
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val argon2Version = input.readInt()
          val memoryKiB = input.readInt()
          val iterations = input.readInt()
          val parallelism = input.readInt()
          val saltLen = input.readInt()
          if (saltLen != 16) {
            return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
          }
          val salt = ByteArray(saltLen)
          input.readFully(salt)

          val argon2Params = Argon2Parameters(
            memoryKiB = memoryKiB,
            iterations = iterations,
            parallelism = parallelism,
            salt = salt,
            version = argon2Version,
          )
          if (!argon2Params.isWithinVaultBounds()) {
            argon2Params.wipeSalt()
            return CryptoResult.Failure(CryptoErrorReason.INVALID_PARAMETERS)
          }

          val passEnvLen = input.readInt()
          if (passEnvLen <= 0 || passEnvLen > VaultConstants.MAX_ENVELOPE_BYTES) {
            argon2Params.wipeSalt()
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val passEnvBytes = ByteArray(passEnvLen)
          input.readFully(passEnvBytes)

          val recEnvLen = input.readInt()
          if (recEnvLen <= 0 || recEnvLen > VaultConstants.MAX_ENVELOPE_BYTES) {
            argon2Params.wipeSalt()
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }
          val recEnvBytes = ByteArray(recEnvLen)
          input.readFully(recEnvBytes)

          if (stream.available() != 0) {
            argon2Params.wipeSalt()
            return CryptoResult.Failure(CryptoErrorReason.MALFORMED_FORMAT)
          }

          val passEnvelope = when (val res = PassphraseEnvelope.decode(passEnvBytes)) {
            is CryptoResult.Success -> res.value
            is CryptoResult.Failure -> {
              argon2Params.wipeSalt()
              return res
            }
          }
          val recEnvelope = when (val res = RecoveryEnvelope.decode(recEnvBytes)) {
            is CryptoResult.Success -> res.value
            is CryptoResult.Failure -> {
              argon2Params.wipeSalt()
              return res
            }
          }

          // Cross-check outer header fields against both inner envelopes (fail closed on any tamper)
          val envelopesConsistent =
            passEnvelope.formatVersion == formatVersion &&
              passEnvelope.vaultId.contentEquals(vaultId) &&
              passEnvelope.securityMode == securityMode &&
              passEnvelope.argon2Parameters == argon2Params &&
              recEnvelope.formatVersion == formatVersion &&
              recEnvelope.vaultId.contentEquals(vaultId) &&
              recEnvelope.securityMode == securityMode

          if (!envelopesConsistent) {
            argon2Params.wipeSalt()
            return CryptoResult.Failure(CryptoErrorReason.INTEGRITY_CHECK_FAILED)
          }

          CryptoResult.Success(
            VaultHeader(
              formatVersion = formatVersion,
              vaultId = vaultId,
              securityMode = securityMode,
              argon2Parameters = argon2Params,
              passphraseEnvelope = passEnvelope,
              recoveryEnvelope = recEnvelope,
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
