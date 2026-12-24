package com.aegisvault.app.vault

import com.aegisvault.app.crypto.AdPurpose
import com.aegisvault.app.crypto.AssociatedDataBuilder
import com.aegisvault.app.crypto.AssociatedDataContext
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import java.io.File
import java.io.IOException
import java.nio.CharBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class VaultError {
  INVALID_PASSPHRASE,
  COMMON_PASSPHRASE,
  UNLOCK_FAILED,
  VAULT_NOT_FOUND,
  CORRUPTED_OR_INVALID_VAULT,
  IO_ERROR,
}

sealed class VaultOperationResult<out T> {
  data class Success<T>(val value: T) : VaultOperationResult<T>()
  data class Failure(val error: VaultError) : VaultOperationResult<Nothing>()
}

class CreatedVaultResult(
  val session: VaultSession,
  val recoveryCodeChars: CharArray,
)

class VaultRepository(
  private val vaultDir: File,
  private val engine: CryptoEngine = DefaultCryptoEngine(),
) {
  private val headerFile: File get() = File(vaultDir, VaultConstants.HEADER_FILE_NAME)
  private val indexFile: File get() = File(vaultDir, VaultConstants.INDEX_FILE_NAME)
  private val objectsDir: File get() = File(vaultDir, VaultConstants.OBJECTS_DIR_NAME)

  fun vaultExists(): Boolean = headerFile.exists() && headerFile.isFile

  suspend fun createStandardVaultAsync(passphrase: CharArray): VaultOperationResult<CreatedVaultResult> =
    withContext(Dispatchers.Default) {
      createStandardVault(passphrase)
    }

  fun createStandardVault(passphrase: CharArray): VaultOperationResult<CreatedVaultResult> {
    val validation = PassphraseValidator.validate(CharBuffer.wrap(passphrase))
    when (validation) {
      PassphraseValidationResult.TooShort -> return VaultOperationResult.Failure(VaultError.INVALID_PASSPHRASE)
      PassphraseValidationResult.CommonPassword -> return VaultOperationResult.Failure(VaultError.COMMON_PASSPHRASE)
      is PassphraseValidationResult.Valid -> Unit
    }

    val vaultId = engine.generateVaultId()
    val vmk = engine.generateVmk()
    val argon2Params = engine.generateArgon2Parameters()
    val recoveryCode = engine.generateRecoveryCode()
    var recoverySecret: ByteArray? = null
    var session: VaultSession? = null

    return try {
      val decodedRecovery = engine.decodeAndVerifyRecoveryCode(recoveryCode)
      recoverySecret = when (decodedRecovery) {
        is CryptoResult.Success -> decodedRecovery.value
        is CryptoResult.Failure -> {
          MemoryWipe.zero(recoveryCode)
          MemoryWipe.zero(vmk)
          argon2Params.wipeSalt()
          return VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }

      val passEnvelope = when (
        val res = engine.sealVmkWithPassphrase(
          vmk = vmk,
          passphrase = passphrase,
          vaultId = vaultId,
          securityMode = SecurityMode.STANDARD,
          parameters = argon2Params,
        )
      ) {
        is CryptoResult.Success -> res.value
        is CryptoResult.Failure -> {
          MemoryWipe.zero(recoveryCode)
          MemoryWipe.zero(vmk)
          argon2Params.wipeSalt()
          return VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }

      val recoveryEnvelope = when (
        val res = engine.sealVmkWithRecoveryCode(
          vmk = vmk,
          recoverySecret = recoverySecret,
          vaultId = vaultId,
          securityMode = SecurityMode.STANDARD,
        )
      ) {
        is CryptoResult.Success -> res.value
        is CryptoResult.Failure -> {
          MemoryWipe.zero(recoveryCode)
          MemoryWipe.zero(vmk)
          argon2Params.wipeSalt()
          return VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }

      val header = VaultHeader(
        formatVersion = VaultConstants.FORMAT_VERSION,
        vaultId = vaultId,
        securityMode = SecurityMode.STANDARD,
        argon2Parameters = argon2Params,
        passphraseEnvelope = passEnvelope,
        recoveryEnvelope = recoveryEnvelope,
      )

      val derivedKeys = engine.deriveVaultKeys(vmk)
      session = VaultSession(
        vaultId = vaultId,
        securityMode = SecurityMode.STANDARD,
        vmk = vmk,
        derivedKeys = derivedKeys,
      )

      if (!vaultDir.exists() && !vaultDir.mkdirs()) {
        session.lock()
        MemoryWipe.zero(recoveryCode)
        return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }
      if (!objectsDir.exists() && !objectsDir.mkdirs()) {
        session.lock()
        MemoryWipe.zero(recoveryCode)
        return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }

      AtomicFileWriter.writeAtomically(headerFile, header.encode())
      val initialIndex = VaultIndex(revision = 0L, items = emptyList())
      when (writeEncryptedIndex(session, initialIndex, revision = 1L)) {
        is VaultOperationResult.Success -> {
          VaultOperationResult.Success(
            CreatedVaultResult(
              session = session,
              recoveryCodeChars = recoveryCode,
            ),
          )
        }
        is VaultOperationResult.Failure -> {
          session.lock()
          MemoryWipe.zero(recoveryCode)
          VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }
    } catch (_: IOException) {
      session?.lock()
      MemoryWipe.zero(recoveryCode)
      VaultOperationResult.Failure(VaultError.IO_ERROR)
    } finally {
      MemoryWipe.zero(vmk)
      MemoryWipe.zero(recoverySecret)
      argon2Params.wipeSalt()
    }
  }

  suspend fun unlockWithPassphraseAsync(passphrase: CharArray): VaultOperationResult<VaultSession> =
    withContext(Dispatchers.Default) {
      unlockWithPassphrase(passphrase)
    }

  fun unlockWithPassphrase(passphrase: CharArray): VaultOperationResult<VaultSession> {
    val header = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return res
    }

    val vmk = when (val openRes = engine.openVmkWithPassphrase(header.passphraseEnvelope, passphrase)) {
      is CryptoResult.Success -> openRes.value
      is CryptoResult.Failure -> {
        header.argon2Parameters.wipeSalt()
        return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      }
    }

    return try {
      val derivedKeys = engine.deriveVaultKeys(vmk)
      val session = VaultSession(
        vaultId = header.vaultId,
        securityMode = header.securityMode,
        vmk = vmk,
        derivedKeys = derivedKeys,
      )
      // Fail closed if the encrypted index is missing, corrupted, or tampered with.
      when (loadIndex(session)) {
        is VaultOperationResult.Success -> VaultOperationResult.Success(session)
        is VaultOperationResult.Failure -> {
          session.lock()
          VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
        }
      }
    } finally {
      MemoryWipe.zero(vmk)
      header.argon2Parameters.wipeSalt()
    }
  }

  suspend fun unlockWithRecoveryCodeAsync(recoveryCodeInput: CharArray): VaultOperationResult<VaultSession> =
    withContext(Dispatchers.Default) {
      unlockWithRecoveryCode(recoveryCodeInput)
    }

  fun unlockWithRecoveryCode(recoveryCodeInput: CharArray): VaultOperationResult<VaultSession> {
    val header = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return res
    }

    val recoverySecret = when (val decoded = engine.decodeAndVerifyRecoveryCode(recoveryCodeInput)) {
      is CryptoResult.Success -> decoded.value
      is CryptoResult.Failure -> {
        header.argon2Parameters.wipeSalt()
        return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      }
    }

    var vmk: ByteArray? = null
    return try {
      vmk = when (val openRes = engine.openVmkWithRecoveryCode(header.recoveryEnvelope, recoverySecret)) {
        is CryptoResult.Success -> openRes.value
        is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      }
      val derivedKeys = engine.deriveVaultKeys(vmk)
      val session = VaultSession(
        vaultId = header.vaultId,
        securityMode = header.securityMode,
        vmk = vmk,
        derivedKeys = derivedKeys,
      )
      when (loadIndex(session)) {
        is VaultOperationResult.Success -> VaultOperationResult.Success(session)
        is VaultOperationResult.Failure -> {
          session.lock()
          VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
        }
      }
    } finally {
      MemoryWipe.zero(recoverySecret)
      MemoryWipe.zero(vmk)
      header.argon2Parameters.wipeSalt()
    }
  }

  suspend fun setNewPassphraseForSessionAsync(
    session: VaultSession,
    newPassphrase: CharArray,
  ): VaultOperationResult<Unit> = withContext(Dispatchers.Default) {
    setNewPassphraseForSession(session, newPassphrase)
  }

  fun setNewPassphraseForSession(
    session: VaultSession,
    newPassphrase: CharArray,
  ): VaultOperationResult<Unit> {
    val validation = PassphraseValidator.validate(CharBuffer.wrap(newPassphrase))
    when (validation) {
      PassphraseValidationResult.TooShort -> return VaultOperationResult.Failure(VaultError.INVALID_PASSPHRASE)
      PassphraseValidationResult.CommonPassword -> return VaultOperationResult.Failure(VaultError.COMMON_PASSPHRASE)
      is PassphraseValidationResult.Valid -> Unit
    }

    if (!session.isActive) return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)

    val existingHeader = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return res
    }
    val newParams = engine.generateArgon2Parameters()
    return try {
      val vaultId = session.copyVaultId()
      val newEnvelope = session.useVmk { vmk ->
        engine.sealVmkWithPassphrase(
          vmk = vmk,
          passphrase = newPassphrase,
          vaultId = vaultId,
          securityMode = existingHeader.securityMode,
          parameters = newParams,
        )
      }
      val sealedEnvelope = when (newEnvelope) {
        is CryptoResult.Success -> newEnvelope.value
        is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }

      val updatedHeader = VaultHeader(
        formatVersion = existingHeader.formatVersion,
        vaultId = existingHeader.vaultId,
        securityMode = existingHeader.securityMode,
        argon2Parameters = newParams,
        passphraseEnvelope = sealedEnvelope,
        recoveryEnvelope = existingHeader.recoveryEnvelope,
      )
      AtomicFileWriter.writeAtomically(headerFile, updatedHeader.encode())
      VaultOperationResult.Success(Unit)
    } catch (_: IOException) {
      VaultOperationResult.Failure(VaultError.IO_ERROR)
    } catch (_: IllegalStateException) {
      VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    } finally {
      newParams.wipeSalt()
      existingHeader.argon2Parameters.wipeSalt()
    }
  }

  suspend fun changePassphraseAsync(
    currentPassphrase: CharArray,
    newPassphrase: CharArray,
  ): VaultOperationResult<Unit> = withContext(Dispatchers.Default) {
    changePassphrase(currentPassphrase, newPassphrase)
  }

  fun changePassphrase(
    currentPassphrase: CharArray,
    newPassphrase: CharArray,
  ): VaultOperationResult<Unit> {
    val validation = PassphraseValidator.validate(CharBuffer.wrap(newPassphrase))
    when (validation) {
      PassphraseValidationResult.TooShort -> return VaultOperationResult.Failure(VaultError.INVALID_PASSPHRASE)
      PassphraseValidationResult.CommonPassword -> return VaultOperationResult.Failure(VaultError.COMMON_PASSPHRASE)
      is PassphraseValidationResult.Valid -> Unit
    }

    val existingHeader = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return res
    }
    var vmk: ByteArray? = null
    val newParams = engine.generateArgon2Parameters()
    return try {
      vmk = when (val openRes = engine.openVmkWithPassphrase(existingHeader.passphraseEnvelope, currentPassphrase)) {
        is CryptoResult.Success -> openRes.value
        is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      }

      val newEnvelope = when (
        val sealRes = engine.sealVmkWithPassphrase(
          vmk = vmk,
          passphrase = newPassphrase,
          vaultId = existingHeader.vaultId,
          securityMode = existingHeader.securityMode,
          parameters = newParams,
        )
      ) {
        is CryptoResult.Success -> sealRes.value
        is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }

      val updatedHeader = VaultHeader(
        formatVersion = existingHeader.formatVersion,
        vaultId = existingHeader.vaultId,
        securityMode = existingHeader.securityMode,
        argon2Parameters = newParams,
        passphraseEnvelope = newEnvelope,
        recoveryEnvelope = existingHeader.recoveryEnvelope,
      )
      AtomicFileWriter.writeAtomically(headerFile, updatedHeader.encode())
      VaultOperationResult.Success(Unit)
    } catch (_: IOException) {
      VaultOperationResult.Failure(VaultError.IO_ERROR)
    } finally {
      MemoryWipe.zero(vmk)
      newParams.wipeSalt()
      existingHeader.argon2Parameters.wipeSalt()
    }
  }

  fun loadIndex(session: VaultSession): VaultOperationResult<VaultIndex> {
    if (!session.isActive) return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    val ciphertext = AtomicFileWriter.readBounded(indexFile, VaultConstants.MAX_INDEX_FILE_BYTES)
      ?: return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)

    val indexAd = AssociatedDataBuilder.build(
      AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.INDEX,
        vaultId = session.copyVaultId(),
        securityMode = session.securityMode,
      ),
    )

    val decrypted = session.useIndexKey { key ->
      engine.decryptSmall(key, ciphertext, indexAd)
    }
    return when (decrypted) {
      is CryptoResult.Success -> {
        try {
          when (val parsed = VaultIndex.decode(decrypted.value)) {
            is CryptoResult.Success -> VaultOperationResult.Success(parsed.value)
            is CryptoResult.Failure -> VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
          }
        } finally {
          MemoryWipe.zero(decrypted.value)
        }
      }
      is CryptoResult.Failure -> VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
  }

  fun saveIndex(session: VaultSession, currentIndex: VaultIndex): VaultOperationResult<VaultIndex> {
    if (!session.isActive) return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    return writeEncryptedIndex(session, currentIndex, revision = currentIndex.revision + 1L)
  }

  fun formatRecoveryGroups(codeChars: CharArray): List<String> =
    engine.formatRecoveryCodeGroups(codeChars)

  fun normalizeRecoveryGroup(groupInput: CharArray): CharArray? =
    engine.normalizeRecoveryGroup(groupInput)

  fun readHeaderForInspection(): VaultOperationResult<VaultHeader> = readAndParseHeader()

  fun headerFileForTest(): File = headerFile

  fun indexFileForTest(): File = indexFile

  private fun writeEncryptedIndex(
    session: VaultSession,
    index: VaultIndex,
    revision: Long,
  ): VaultOperationResult<VaultIndex> {
    val updated = index.copy(revision = revision)
    val encoded = updated.encode()
    val indexAd = AssociatedDataBuilder.build(
      AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.INDEX,
        vaultId = session.copyVaultId(),
        securityMode = session.securityMode,
      ),
    )
    return try {
      val encrypted = session.useIndexKey { key ->
        engine.encryptSmall(key, encoded, indexAd)
      }
      AtomicFileWriter.writeAtomically(indexFile, encrypted)
      VaultOperationResult.Success(updated)
    } catch (_: IOException) {
      VaultOperationResult.Failure(VaultError.IO_ERROR)
    } finally {
      MemoryWipe.zero(encoded)
    }
  }

  private fun readAndParseHeader(): VaultOperationResult<VaultHeader> {
    if (!vaultExists()) {
      return VaultOperationResult.Failure(VaultError.VAULT_NOT_FOUND)
    }
    val bytes = AtomicFileWriter.readBounded(headerFile, VaultConstants.MAX_HEADER_FILE_BYTES)
      ?: return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    return when (val parsed = VaultHeader.decode(bytes)) {
      is CryptoResult.Success -> VaultOperationResult.Success(parsed.value)
      is CryptoResult.Failure -> VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
  }
}
