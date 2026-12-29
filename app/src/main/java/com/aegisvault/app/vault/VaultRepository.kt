package com.aegisvault.app.vault

import com.aegisvault.app.crypto.AdPurpose
import com.aegisvault.app.crypto.AssociatedDataBuilder
import com.aegisvault.app.crypto.AssociatedDataContext
import com.aegisvault.app.crypto.BiometricEnvelope
import com.aegisvault.app.crypto.BiometricKeyDeleter
import com.aegisvault.app.crypto.BiometricKeyManager
import com.aegisvault.app.crypto.AndroidFortressKeyProvider
import com.aegisvault.app.crypto.Argon2Parameters
import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoErrorReason
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressCryptoResult
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.FortressKeyVerification
import com.aegisvault.app.crypto.HardwareLevelCheckResult
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.PassphraseEnvelope
import com.aegisvault.app.crypto.SecurityMode
import java.nio.ByteBuffer
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.CharBuffer
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class VaultError {
  INVALID_PASSPHRASE,
  COMMON_PASSPHRASE,
  UNLOCK_FAILED,
  VAULT_NOT_FOUND,
  CORRUPTED_OR_INVALID_VAULT,
  IO_ERROR,
  UNSUPPORTED_FILE_TYPE,
  FILE_TOO_LARGE,
  IMPORT_CANCELLED,
  LOW_STORAGE,
  INVALID_NAME,
  ITEM_NOT_FOUND,
  DAMAGED_ITEM,
  VAULT_ALREADY_EXISTS,
  VAULT_TYPE_ALREADY_EXISTS,
  SESSION_VAULT_MISMATCH,
  VAULT_FULL,
  HARDWARE_KEY_UNAVAILABLE,
  HARDWARE_KEY_TEMPORARY_ERROR,
  HARDWARE_KEY_MISMATCH,
  FORTRESS_HARDWARE_UNAVAILABLE,
  NEWER_VERSION,
}

enum class VaultItemIntegrity {
  OK,
  MISSING_FILE,
  WRONG_LENGTH,
}

data class DashboardVaultItem(
  val metadata: VaultItemMetadata,
  val integrity: VaultItemIntegrity,
) {
  val id: String get() = metadata.objectFileName()
  val isDamaged: Boolean get() = integrity != VaultItemIntegrity.OK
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
  private val biometricKeyDeleter: BiometricKeyDeleter = BiometricKeyManager,
  private val fortressKeyProvider: FortressKeyProvider = AndroidFortressKeyProvider,
  private val wallClockMs: () -> Long = { System.currentTimeMillis() },
  internal val slotLock: Any = Any(),
  private val registryConstraint: VaultRegistryConstraint? = null,
  val slotId: String = vaultDir.name,
) {
  private val indexLock = Any()

  /** Photos taken while this vault is locked. Used only by Blackbox. */
  val snapInbox = SnapInbox(vaultDir, engine)

  // Set once the item list came from its copy. The main file is then not trusted for clean-up.
  @Volatile
  private var indexWasRescued = false
  private val headerLock = Any()
  private val biometricLock = Any()
  private val usageLock = Any()
  private val usageExecutor: java.util.concurrent.ExecutorService =
    java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "aegis-usage-$slotId").apply { isDaemon = true }
    }
  private val headerFile: File get() = File(vaultDir, VaultConstants.HEADER_FILE_NAME)
  private val indexFile: File get() = File(vaultDir, VaultConstants.INDEX_FILE_NAME)
  private val headerCopyFile: File get() = File(vaultDir, VaultConstants.HEADER_COPY_FILE_NAME)
  private val indexCopyFile: File get() = File(vaultDir, VaultConstants.INDEX_COPY_FILE_NAME)
  private val keepUnlistedFile: File get() = File(vaultDir, VaultConstants.KEEP_UNLISTED_FILE_NAME)
  private val usageFile: File get() = File(vaultDir, VaultConstants.USAGE_FILE_NAME)
  private val objectsDir: File get() = File(vaultDir, VaultConstants.OBJECTS_DIR_NAME)
  private val biometricFile: File get() = File(vaultDir, VaultConstants.BIOMETRIC_FILE_NAME)
  // Memory aid only (tracks when passphrase was last typed to remind every 7 days); NOT a security control.
  private val passphraseCheckFile: File get() = File(vaultDir, VaultConstants.PASSPHRASE_CHECK_FILE_NAME)

  fun vaultExists(): Boolean = headerFile.isFile || headerCopyFile.isFile

  /**
   * In-memory prepared vault that has NOT written anything to disk yet.
   * Must be either committed via [commitPreparedVault] after the recovery code is verified,
   * or wiped via [wipe].
   */
  class PreparedVault internal constructor(
    internal val header: VaultHeader,
    val session: VaultSession,
    val recoveryCodeChars: CharArray,
    private val onAbortCleanup: (() -> Unit)? = null,
  ) {
    private val lifecycleLock = Any()
    private var commitInProgress = false
    private var commitSucceeded = false
    private var wiped = false
    private var deferredWipeRequested = false
    private var deferredWipeLockSession = false

    internal fun beginCommit(): ByteArray? = synchronized(lifecycleLock) {
      if (wiped || commitInProgress || !session.isActive) return null
      commitInProgress = true
      try {
        header.encode()
      } catch (_: Exception) {
        commitInProgress = false
        null
      }
    }

    internal fun finishCommit(succeeded: Boolean) {
      val runDeferredWipe: Boolean
      val lockAfter: Boolean
      synchronized(lifecycleLock) {
        commitInProgress = false
        commitSucceeded = succeeded
        runDeferredWipe = deferredWipeRequested
        lockAfter = deferredWipeLockSession
        if (runDeferredWipe) {
          wiped = true
          deferredWipeRequested = false
          deferredWipeLockSession = false
        }
      }
      if (runDeferredWipe) {
        MemoryWipe.zero(recoveryCodeChars)
        header.argon2Parameters.wipeSalt()
        if (!succeeded) {
          onAbortCleanup?.invoke()
        }
        if (lockAfter) {
          session.lock()
        }
      }
    }

    internal fun wasWipeRequestedDuringCommit(): Boolean = synchronized(lifecycleLock) {
      wiped && !commitInProgress
    }

    fun wipe(lockSession: Boolean = true) {
      val shouldLockNow: Boolean
      val shouldAbortCleanup: Boolean
      synchronized(lifecycleLock) {
        if (commitInProgress) {
          // Defer wipe until the commit finishes so we never zero the salt mid-encode or block main thread.
          deferredWipeRequested = true
          deferredWipeLockSession = deferredWipeLockSession || lockSession
          return
        }
        if (wiped) {
          shouldLockNow = lockSession && !commitSucceeded
          shouldAbortCleanup = false
        } else {
          wiped = true
          shouldLockNow = lockSession
          shouldAbortCleanup = !commitSucceeded
        }
      }
      MemoryWipe.zero(recoveryCodeChars)
      header.argon2Parameters.wipeSalt()
      if (shouldAbortCleanup) {
        onAbortCleanup?.invoke()
      }
      if (shouldLockNow) {
        session.lock()
      }
    }
  }

  suspend fun prepareStandardVaultAsync(passphrase: CharArray): VaultOperationResult<PreparedVault> =
    prepareVaultAsync(passphrase, SecurityMode.STANDARD)

  suspend fun prepareVaultAsync(
    passphrase: CharArray,
    securityMode: SecurityMode,
  ): VaultOperationResult<PreparedVault> = withContext(Dispatchers.Default) {
    prepareVault(passphrase, securityMode)
  }

  fun prepareStandardVault(passphrase: CharArray): VaultOperationResult<PreparedVault> =
    prepareVault(passphrase, SecurityMode.STANDARD)

  fun prepareVault(
    passphrase: CharArray,
    securityMode: SecurityMode,
  ): VaultOperationResult<PreparedVault> {
    if (securityMode == SecurityMode.PASSPHRASE_ONLY) {
      return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
    val validation = PassphraseValidator.validate(CharBuffer.wrap(passphrase))
    when (validation) {
      PassphraseValidationResult.TooShort -> return VaultOperationResult.Failure(VaultError.INVALID_PASSPHRASE)
      PassphraseValidationResult.CommonPassword -> return VaultOperationResult.Failure(VaultError.COMMON_PASSPHRASE)
      is PassphraseValidationResult.Valid -> Unit
    }
    val precheckError = synchronized(slotLock) {
      when {
        hasExistingVaultDataForCommit() -> VaultError.VAULT_ALREADY_EXISTS
        else -> registryConstraint?.checkCanCreateMode(vaultDir, securityMode, null)
      }
    }
    if (precheckError != null) {
      return VaultOperationResult.Failure(precheckError)
    }

    val vaultId = engine.generateVaultId()
    val vmk = engine.generateVmk()
    val argon2Params = engine.generateArgon2Parameters()
    val recoveryCode = engine.generateRecoveryCode()
    var recoverySecret: ByteArray? = null
    var createdFortressKey = false
    var succeeded = false

    return try {
      if (securityMode == SecurityMode.HARDWARE_BOUND) {
        when (val keyRes = FortressKeyVerification.generateAndVerify(fortressKeyProvider, vaultId, engine)) {
          is FortressCryptoResult.Success -> {
            if (keyRes.value == HardwareSecurityLevel.NONE) {
              fortressKeyProvider.deleteKey(vaultId)
              MemoryWipe.zero(recoveryCode)
              return VaultOperationResult.Failure(VaultError.FORTRESS_HARDWARE_UNAVAILABLE)
            }
            createdFortressKey = true
          }
          is FortressCryptoResult.TemporaryFailure -> {
            MemoryWipe.zero(recoveryCode)
            return VaultOperationResult.Failure(VaultError.HARDWARE_KEY_TEMPORARY_ERROR)
          }
          is FortressCryptoResult.HardwareUnavailable,
          FortressCryptoResult.KeyMissing,
          FortressCryptoResult.KeyInvalidated,
          FortressCryptoResult.AuthenticationFailed,
          -> {
            MemoryWipe.zero(recoveryCode)
            return VaultOperationResult.Failure(VaultError.FORTRESS_HARDWARE_UNAVAILABLE)
          }
        }
      }

      val decodedRecovery = engine.decodeAndVerifyRecoveryCode(recoveryCode)
      recoverySecret = when (decodedRecovery) {
        is CryptoResult.Success -> decodedRecovery.value
        is CryptoResult.Failure -> {
          MemoryWipe.zero(recoveryCode)
          return VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }

      val passEnvelope = when (
        val res = sealPassphraseEnvelopeForMode(
          vmk = vmk,
          passphrase = passphrase,
          vaultId = vaultId,
          securityMode = securityMode,
          parameters = argon2Params,
        )
      ) {
        is VaultOperationResult.Success -> res.value
        is VaultOperationResult.Failure -> {
          MemoryWipe.zero(recoveryCode)
          return res
        }
      }

      val recoveryEnvelope = when (
        val res = engine.sealVmkWithRecoveryCode(
          vmk = vmk,
          recoverySecret = recoverySecret,
          vaultId = vaultId,
          securityMode = securityMode,
        )
      ) {
        is CryptoResult.Success -> res.value
        is CryptoResult.Failure -> {
          MemoryWipe.zero(recoveryCode)
          return VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }

      val header = VaultHeader(
        formatVersion = VaultConstants.FORMAT_VERSION,
        vaultId = vaultId,
        securityMode = securityMode,
        argon2Parameters = argon2Params,
        passphraseEnvelope = passEnvelope,
        recoveryEnvelope = recoveryEnvelope,
      )

      val derivedKeys = engine.deriveVaultKeys(vmk)
      val session = VaultSession(
        vaultId = vaultId,
        securityMode = securityMode,
        vmk = vmk,
        derivedKeys = derivedKeys,
      )
      val cleanup: (() -> Unit)? = if (createdFortressKey) {
        val vaultIdCopy = vaultId.copyOf()
        val action: () -> Unit = { fortressKeyProvider.deleteKey(vaultIdCopy) }
        action
      } else {
        null
      }
      succeeded = true
      VaultOperationResult.Success(
        PreparedVault(
          header = header,
          session = session,
          recoveryCodeChars = recoveryCode,
          onAbortCleanup = cleanup,
        ),
      )
    } finally {
      MemoryWipe.zero(vmk)
      MemoryWipe.zero(recoverySecret)
      if (!succeeded) {
        argon2Params.wipeSalt()
        if (createdFortressKey) {
          fortressKeyProvider.deleteKey(vaultId)
        }
      }
    }
  }

  suspend fun commitPreparedVaultAsync(prepared: PreparedVault): VaultOperationResult<VaultSession> =
    withContext(Dispatchers.IO) {
      commitPreparedVault(prepared)
    }

  /**
   * Commits a previously prepared vault to disk. Refuses to overwrite if a header, index, or any
   * object file already exists. Writes `index` FIRST and `header` LAST so an interrupted creation
   * is never mistaken for a usable vault. Deletes only files/directories created by this call.
   */
  fun commitPreparedVault(prepared: PreparedVault): VaultOperationResult<VaultSession> =
    synchronized(slotLock) {
      synchronized(headerLock) {
        synchronized(indexLock) {
          // Encode complete header bytes BEFORE writing any file and guard against concurrent wipe.
          val headerBytes = prepared.beginCommit()
            ?: return@synchronized VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)

          var createdVaultDir = false
          var createdObjectsDir = false
          var wroteIndex = false
          var wroteHeader = false
          var succeeded = false
          try {
            if (!prepared.session.isActive) {
              return@synchronized VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
            }
            if (hasExistingVaultDataForCommit()) {
              return@synchronized VaultOperationResult.Failure(VaultError.VAULT_ALREADY_EXISTS)
            }
            registryConstraint?.checkCanCreateMode(
              targetDir = vaultDir,
              mode = prepared.header.securityMode,
              vaultId = prepared.header.vaultId,
            )?.let { constraintError ->
              return@synchronized VaultOperationResult.Failure(constraintError)
            }
            if (!vaultDir.exists()) {
              if (!vaultDir.mkdirs()) {
                return@synchronized VaultOperationResult.Failure(VaultError.IO_ERROR)
              }
              createdVaultDir = true
            }
            if (!objectsDir.exists()) {
              if (!objectsDir.mkdirs()) {
                return@synchronized VaultOperationResult.Failure(VaultError.IO_ERROR)
              }
              createdObjectsDir = true
            }

            // Re-check inside lock before creating any files.
            if (hasExistingVaultArtifacts()) {
              return@synchronized VaultOperationResult.Failure(VaultError.VAULT_ALREADY_EXISTS)
            }

          // Write index FIRST so a partial creation has no header and is not treated as a vault.
          val initialIndex = VaultIndex(revision = 0L, items = emptyList())
          val indexRes = writeEncryptedIndex(prepared.session, initialIndex, revision = 1L)
          if (indexRes is VaultOperationResult.Failure) {
            return@synchronized indexRes
          }
          wroteIndex = true

          // Write pre-encoded header LAST as the commit point.
          AtomicFileWriter.writeAtomically(headerFile, headerBytes)
          wroteHeader = true
          succeeded = true
          healHeaderFiles()
          recordPassphraseTypedNow()
          VaultOperationResult.Success(prepared.session)
        } catch (_: IOException) {
          VaultOperationResult.Failure(VaultError.IO_ERROR)
        } catch (_: IllegalStateException) {
          VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
        } finally {
          MemoryWipe.zero(headerBytes)
          if (!succeeded) {
            if (wroteHeader && headerFile.exists()) headerFile.delete()
            if (!wroteHeader) headerCopyFile.delete()
            if (wroteIndex) {
              indexFile.delete()
              indexCopyFile.delete()
            }
            if (createdObjectsDir && objectsDir.exists()) objectsDir.delete()
            if (createdVaultDir && vaultDir.exists()) vaultDir.delete()
            if (!wroteHeader && prepared.header.securityMode == SecurityMode.HARDWARE_BOUND) {
              fortressKeyProvider.deleteKey(prepared.header.vaultId)
            }
          }
          prepared.finishCommit(succeeded)
        }
      }
      }
    }

  suspend fun createStandardVaultAsync(passphrase: CharArray): VaultOperationResult<CreatedVaultResult> =
    withContext(Dispatchers.Default) {
      createStandardVault(passphrase)
    }

  fun createStandardVault(passphrase: CharArray): VaultOperationResult<CreatedVaultResult> {
    val prepared = when (val prepRes = prepareStandardVault(passphrase)) {
      is VaultOperationResult.Success -> prepRes.value
      is VaultOperationResult.Failure -> return prepRes
    }
    return when (val commitRes = commitPreparedVault(prepared)) {
      is VaultOperationResult.Success -> {
        val codeCopy = prepared.recoveryCodeChars.copyOf()
        prepared.wipe(lockSession = false)
        VaultOperationResult.Success(
          CreatedVaultResult(
            session = commitRes.value,
            recoveryCodeChars = codeCopy,
          ),
        )
      }
      is VaultOperationResult.Failure -> {
        prepared.wipe(lockSession = true)
        commitRes
      }
    }
  }

  internal fun hasExistingVaultArtifacts(): Boolean {
    if (vaultDir.exists() && !vaultDir.isDirectory) return true
    if (headerFile.exists() || indexFile.exists()) return true
    if (headerCopyFile.exists() || indexCopyFile.exists()) return true
    if (objectsDir.exists() && objectsDir.isDirectory) {
      val children = objectsDir.listFiles()
      if (children != null && children.isNotEmpty()) return true
    }
    return false
  }

  internal fun hasExistingVaultDataForCommit(): Boolean {
    if (hasExistingVaultArtifacts()) return true
    if (vaultDir.exists() && vaultDir.isDirectory) {
      val children = vaultDir.listFiles()
      if (children == null || children.isNotEmpty()) return true
    }
    return false
  }

  /**
   * True ONLY when there is no header file and no files inside `objects/`, yet leftover files
   * (such as an `index` or temp file from an interrupted setup) remain in `vaultDir`.
   */
  fun hasUnfinishedSetupArtifacts(): Boolean {
    if (headerFile.exists() || headerCopyFile.exists()) return false
    if (objectsDir.exists() && objectsDir.isDirectory) {
      val objChildren = objectsDir.listFiles() ?: return false
      if (objChildren.isNotEmpty()) return false
    }
    if (!vaultDir.exists() || !vaultDir.isDirectory) return false
    val entries = vaultDir.listFiles() ?: return false
    return entries.any { entry ->
      entry.isFile && entry.name != VaultConstants.HEADER_FILE_NAME
    }
  }

  /**
   * Removes leftover files from an interrupted vault creation. Strictly refuses to delete
   * anything if a `header` file or any file inside `objects/` exists.
   */
  fun removeUnfinishedSetup(): Boolean = synchronized(headerLock) {
    synchronized(indexLock) {
      if (!hasUnfinishedSetupArtifacts()) return@synchronized false
      val entries = vaultDir.listFiles() ?: return@synchronized false
      var allDeleted = true
      for (entry in entries) {
        if (entry.isFile && entry.name != VaultConstants.HEADER_FILE_NAME) {
          if (!entry.delete()) allDeleted = false
        } else if (entry.isDirectory && entry.name == VaultConstants.OBJECTS_DIR_NAME) {
          val children = entry.listFiles()
          if (children != null && children.isEmpty()) {
            entry.delete()
          } else {
            return@synchronized false
          }
        }
      }
      if (vaultDir.exists()) {
        val remaining = vaultDir.listFiles()
        if (remaining != null && remaining.isEmpty()) {
          vaultDir.delete()
        }
      }
      allDeleted
    }
  }

  /** If the caller is cancelled while a vault is opening, nobody receives the session, so wipe it. */
  private suspend fun openSessionOrWipe(
    open: () -> VaultOperationResult<VaultSession>,
  ): VaultOperationResult<VaultSession> {
    var opened: VaultSession? = null
    return try {
      withContext(Dispatchers.Default) {
        open().also { opened = (it as? VaultOperationResult.Success)?.value }
      }
    } catch (e: CancellationException) {
      opened?.lock()
      throw e
    }
  }

  suspend fun unlockWithPassphraseAsync(passphrase: CharArray): VaultOperationResult<VaultSession> =
    openSessionOrWipe { unlockWithPassphrase(passphrase) }

  fun unlockWithPassphrase(passphrase: CharArray): VaultOperationResult<VaultSession> {
    var header = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return res
    }
    if (!isSupportedMode(header.securityMode)) {
      header.argon2Parameters.wipeSalt()
      return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }

    var opened = openPassphraseEnvelopeForMode(header, passphrase)
    if (opened is VaultOperationResult.Failure) {
      // The two header files are always written together, so a difference means one is damaged.
      readDifferentHeaderCopy(header) { samePassphrasePart(it, header) }?.let { copy ->
        val fromCopy = openPassphraseEnvelopeForMode(copy, passphrase)
        if (fromCopy is VaultOperationResult.Success) {
          header.argon2Parameters.wipeSalt()
          header = copy
          opened = fromCopy
        } else {
          copy.argon2Parameters.wipeSalt()
        }
      }
    }
    val vmk = when (val openRes = opened) {
      is VaultOperationResult.Success -> openRes.value
      is VaultOperationResult.Failure -> {
        header.argon2Parameters.wipeSalt()
        return openRes
      }
    }

    return try {
      healHeaderFiles(provenPassphrase = header)
      val derivedKeys = engine.deriveVaultKeys(vmk)
      val session = VaultSession(
        vaultId = header.vaultId,
        securityMode = header.securityMode,
        vmk = vmk,
        derivedKeys = derivedKeys,
      )
      // Fail closed if the encrypted index is missing, corrupted, or tampered with.
      when (val loaded = loadIndexAndCleanUp(session)) {
        is VaultOperationResult.Success -> {
          if (header.securityMode == SecurityMode.HARDWARE_BOUND && hasBiometricEnvelope()) {
            deleteBiometricEnrollment(header.vaultId)
          }
          recordPassphraseTypedNow()
          VaultOperationResult.Success(session)
        }
        is VaultOperationResult.Failure -> {
          session.lock()
          VaultOperationResult.Failure(
            if (loaded.error == VaultError.NEWER_VERSION) loaded.error else VaultError.CORRUPTED_OR_INVALID_VAULT,
          )
        }
      }
    } finally {
      MemoryWipe.zero(vmk)
      header.argon2Parameters.wipeSalt()
    }
  }

  /**
   * Completes vault unlock from a VMK decrypted by the hardware-backed biometric Keystore cipher.
   * Performs the exact same header mode check, derived-key setup, index verification, and orphan
   * cleanup as passphrase unlock. Zeroes [decryptedVmk] before returning.
   */
  suspend fun unlockWithDecryptedVmkAsync(
    header: VaultHeader,
    decryptedVmk: ByteArray,
  ): VaultOperationResult<VaultSession> = openSessionOrWipe { unlockWithDecryptedVmk(header, decryptedVmk) }

  fun unlockWithDecryptedVmk(
    header: VaultHeader,
    decryptedVmk: ByteArray,
  ): VaultOperationResult<VaultSession> {
    return try {
      if (header.securityMode != SecurityMode.STANDARD ||
        decryptedVmk.size != com.aegisvault.app.crypto.CryptoConstants.VMK_SIZE_BYTES
      ) {
        return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
      }
      val diskHeader = when (val res = readAndParseHeader()) {
        is VaultOperationResult.Success -> res.value
        is VaultOperationResult.Failure -> return res
      }
      val matchesDiskHeader = try {
        MessageDigest.isEqual(diskHeader.vaultId, header.vaultId) &&
          diskHeader.securityMode == header.securityMode
      } finally {
        diskHeader.argon2Parameters.wipeSalt()
      }
      if (!matchesDiskHeader) {
        return VaultOperationResult.Failure(VaultError.SESSION_VAULT_MISMATCH)
      }
      healHeaderFiles()
      val derivedKeys = engine.deriveVaultKeys(decryptedVmk)
      val session = VaultSession(
        vaultId = header.vaultId,
        securityMode = header.securityMode,
        vmk = decryptedVmk,
        derivedKeys = derivedKeys,
      )
      when (val loaded = loadIndexAndCleanUp(session)) {
        is VaultOperationResult.Success -> {
          VaultOperationResult.Success(session)
        }
        is VaultOperationResult.Failure -> {
          session.lock()
          VaultOperationResult.Failure(
            if (loaded.error == VaultError.NEWER_VERSION) loaded.error else VaultError.CORRUPTED_OR_INVALID_VAULT,
          )
        }
      }
    } catch (_: Exception) {
      VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    } finally {
      MemoryWipe.zero(decryptedVmk)
      header.argon2Parameters.wipeSalt()
    }
  }

  fun hasBiometricEnvelope(): Boolean = synchronized(biometricLock) {
    biometricFile.exists() && biometricFile.isFile
  }

  fun saveBiometricEnvelope(envelope: BiometricEnvelope): VaultOperationResult<Unit> =
    synchronized(biometricLock) {
      return try {
        val headerRes = readAndParseHeader()
        if (headerRes is VaultOperationResult.Success) {
          val mode = headerRes.value.securityMode
          headerRes.value.argon2Parameters.wipeSalt()
          if (mode != SecurityMode.STANDARD) {
            return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
          }
        }
        if (envelope.securityMode != SecurityMode.STANDARD) {
          return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
        }
        val bytes = envelope.encode()
        if (bytes.size > VaultConstants.MAX_BIOMETRIC_FILE_BYTES) {
          return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
        }
        AtomicFileWriter.writeAtomically(biometricFile, bytes)
        VaultOperationResult.Success(Unit)
      } catch (_: IOException) {
        VaultOperationResult.Failure(VaultError.IO_ERROR)
      } catch (_: IllegalArgumentException) {
        VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
      }
    }

  fun readBiometricEnvelope(
    expectedVaultId: ByteArray? = null,
  ): VaultOperationResult<BiometricEnvelope> = synchronized(biometricLock) {
    if (!biometricFile.exists() || !biometricFile.isFile) {
      return@synchronized VaultOperationResult.Failure(VaultError.ITEM_NOT_FOUND)
    }
    val fileLen = biometricFile.length()
    if (fileLen <= 0L || fileLen > VaultConstants.MAX_BIOMETRIC_FILE_BYTES.toLong()) {
      return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
    val raw = try {
      biometricFile.readBytes()
    } catch (_: IOException) {
      return@synchronized VaultOperationResult.Failure(VaultError.IO_ERROR)
    }
    val envelope = when (val decoded = BiometricEnvelope.decode(raw)) {
      is CryptoResult.Success -> decoded.value
      is CryptoResult.Failure -> return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
    if (expectedVaultId != null && !envelope.vaultId.contentEquals(expectedVaultId)) {
      return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
    if (envelope.securityMode != SecurityMode.STANDARD) {
      return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
    VaultOperationResult.Success(envelope)
  }

  /**
   * Deletes both the Android Keystore biometric key and `vault/biometric`.
   * Safe to call even if either is already missing.
   */
  fun deleteBiometricEnrollment(vaultId: ByteArray? = null) {
    synchronized(biometricLock) {
      val resolvedVaultId = vaultId ?: run {
        when (val h = readAndParseHeader()) {
          is VaultOperationResult.Success -> {
            val copy = h.value.vaultId.copyOf()
            h.value.argon2Parameters.wipeSalt()
            copy
          }
          is VaultOperationResult.Failure -> null
        }
      }
      if (resolvedVaultId != null && resolvedVaultId.size == VaultConstants.VAULT_ID_BYTES) {
        biometricKeyDeleter.deleteKey(resolvedVaultId)
      }
      if (biometricFile.exists()) {
        biometricFile.delete()
      }
    }
  }

  /**
   * Memory aid only (NOT a security control): records the current wall-clock time when the user
   * successfully enters their passphrase so the app can remind them every 7 days.
   */
  fun recordPassphraseTypedNow() {
    try {
      if (!vaultDir.exists()) return
      val bytes = ByteBuffer.allocate(Long.SIZE_BYTES).putLong(wallClockMs()).array()
      AtomicFileWriter.writeAtomically(passphraseCheckFile, bytes)
    } catch (_: Exception) {
      // Non-fatal memory aid failure; never block unlock or passphrase updates.
    }
  }

  /**
   * Memory aid only (NOT a security control): returns true when the passphrase has not been typed
   * within the last 7 days (or the reminder file is missing/unreadable).
   */
  fun isPassphraseReminderDue(): Boolean {
    return try {
      if (!passphraseCheckFile.exists() || passphraseCheckFile.length() != Long.SIZE_BYTES.toLong()) {
        return true
      }
      val bytes = passphraseCheckFile.readBytes()
      if (bytes.size != Long.SIZE_BYTES) return true
      val lastTypedMs = ByteBuffer.wrap(bytes).long
      val now = wallClockMs()
      if (lastTypedMs <= 0L || lastTypedMs > now + 24L * 60L * 60L * 1000L) return true
      (now - lastTypedMs) >= VaultConstants.PASSPHRASE_MEMORY_AID_INTERVAL_MS
    } catch (_: Exception) {
      true
    }
  }

  fun biometricFileForTest(): File = biometricFile

  suspend fun unlockWithRecoveryCodeAsync(recoveryCodeInput: CharArray): VaultOperationResult<VaultSession> =
    openSessionOrWipe { unlockWithRecoveryCode(recoveryCodeInput) }

  fun unlockWithRecoveryCode(recoveryCodeInput: CharArray): VaultOperationResult<VaultSession> {
    val header = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return res
    }
    if (!isSupportedMode(header.securityMode)) {
      header.argon2Parameters.wipeSalt()
      return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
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
        is CryptoResult.Success -> {
          healHeaderFiles(provenRecovery = header)
          openRes.value
        }
        is CryptoResult.Failure -> {
          val copy = readDifferentHeaderCopy(header) { sameRecoveryPart(it, header) }
            ?: return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
          try {
            when (val fromCopy = engine.openVmkWithRecoveryCode(copy.recoveryEnvelope, recoverySecret)) {
              is CryptoResult.Success -> {
                healHeaderFiles(provenRecovery = copy)
                fromCopy.value
              }
              is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
            }
          } finally {
            copy.argon2Parameters.wipeSalt()
          }
        }
      }
      val derivedKeys = engine.deriveVaultKeys(vmk)
      val session = VaultSession(
        vaultId = header.vaultId,
        securityMode = header.securityMode,
        vmk = vmk,
        derivedKeys = derivedKeys,
      )
      when (val loaded = loadIndexAndCleanUp(session)) {
        is VaultOperationResult.Success -> {
          VaultOperationResult.Success(session)
        }
        is VaultOperationResult.Failure -> {
          session.lock()
          VaultOperationResult.Failure(
            if (loaded.error == VaultError.NEWER_VERSION) loaded.error else VaultError.CORRUPTED_OR_INVALID_VAULT,
          )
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

    return synchronized(headerLock) {
      if (!session.isActive) return@synchronized VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      val existingHeader = when (val res = readAndParseHeader()) {
        is VaultOperationResult.Success -> res.value
        is VaultOperationResult.Failure -> return@synchronized res
      }
      if (!isSupportedMode(existingHeader.securityMode)) {
        existingHeader.argon2Parameters.wipeSalt()
        return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
      }
      val sessionVaultId = try {
        session.copyVaultId()
      } catch (_: IllegalStateException) {
        existingHeader.argon2Parameters.wipeSalt()
        return@synchronized VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      }
      if (!MessageDigest.isEqual(sessionVaultId, existingHeader.vaultId) ||
        session.securityMode != existingHeader.securityMode
      ) {
        MemoryWipe.zero(sessionVaultId)
        existingHeader.argon2Parameters.wipeSalt()
        return@synchronized VaultOperationResult.Failure(VaultError.SESSION_VAULT_MISMATCH)
      }
      val newParams = engine.generateArgon2Parameters()
      var regeneratedFortressKey = false
      val vaultId = sessionVaultId
      var headerCommitted = false
      try {
        if (existingHeader.securityMode == SecurityMode.HARDWARE_BOUND) {
          val needsNewKey = when (val levelCheck = fortressKeyProvider.checkKeyLevel(vaultId)) {
            is HardwareLevelCheckResult.VerifiedHardware -> {
              if (levelCheck.level == HardwareSecurityLevel.NONE) {
                true
              } else {
                when (FortressKeyVerification.verifyRoundTrip(fortressKeyProvider, vaultId, engine)) {
                  is FortressCryptoResult.Success -> false
                  is FortressCryptoResult.TemporaryFailure -> {
                    return@synchronized VaultOperationResult.Failure(VaultError.HARDWARE_KEY_TEMPORARY_ERROR)
                  }
                  is FortressCryptoResult.HardwareUnavailable,
                  FortressCryptoResult.KeyMissing,
                  FortressCryptoResult.KeyInvalidated,
                  FortressCryptoResult.AuthenticationFailed,
                  -> true
                }
              }
            }
            is HardwareLevelCheckResult.CouldNotCheck -> {
              return@synchronized VaultOperationResult.Failure(VaultError.HARDWARE_KEY_TEMPORARY_ERROR)
            }
            HardwareLevelCheckResult.KeyMissing,
            HardwareLevelCheckResult.ConfirmedSoftware,
            HardwareLevelCheckResult.KeyInvalidated,
            -> true
          }

          if (needsNewKey) {
            when (val keyRes = FortressKeyVerification.generateAndVerify(fortressKeyProvider, vaultId, engine)) {
              is FortressCryptoResult.Success -> {
                if (keyRes.value == HardwareSecurityLevel.NONE) {
                  fortressKeyProvider.deleteKey(vaultId)
                  return@synchronized VaultOperationResult.Failure(VaultError.FORTRESS_HARDWARE_UNAVAILABLE)
                }
                regeneratedFortressKey = true
              }
              is FortressCryptoResult.TemporaryFailure -> {
                return@synchronized VaultOperationResult.Failure(VaultError.HARDWARE_KEY_TEMPORARY_ERROR)
              }
              is FortressCryptoResult.HardwareUnavailable,
              FortressCryptoResult.KeyMissing,
              FortressCryptoResult.KeyInvalidated,
              FortressCryptoResult.AuthenticationFailed,
              -> {
                return@synchronized VaultOperationResult.Failure(VaultError.FORTRESS_HARDWARE_UNAVAILABLE)
              }
            }
          }
        }

        val newEnvelope = session.useVmk { vmk ->
          sealPassphraseEnvelopeForMode(
            vmk = vmk,
            passphrase = newPassphrase,
            vaultId = vaultId,
            securityMode = existingHeader.securityMode,
            parameters = newParams,
          )
        }
        val sealedEnvelope = when (newEnvelope) {
          is VaultOperationResult.Success -> newEnvelope.value
          is VaultOperationResult.Failure -> return@synchronized newEnvelope
        }

        val updatedHeader = VaultHeader(
          formatVersion = existingHeader.formatVersion,
          vaultId = existingHeader.vaultId,
          securityMode = existingHeader.securityMode,
          argon2Parameters = newParams,
          passphraseEnvelope = sealedEnvelope,
          recoveryEnvelope = existingHeader.recoveryEnvelope,
        )
        writeHeaderFiles(updatedHeader, newPassphrase = true)
        headerCommitted = true
        deleteBiometricEnrollment(existingHeader.vaultId)
        recordPassphraseTypedNow()
        VaultOperationResult.Success(Unit)
      } catch (_: IOException) {
        VaultOperationResult.Failure(VaultError.IO_ERROR)
      } catch (_: IllegalStateException) {
        VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      } finally {
        if (regeneratedFortressKey && !headerCommitted) {
          fortressKeyProvider.deleteKey(vaultId)
        }
        newParams.wipeSalt()
        existingHeader.argon2Parameters.wipeSalt()
      }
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

    return synchronized(headerLock) {
      val existingHeader = when (val res = readAndParseHeader()) {
        is VaultOperationResult.Success -> res.value
        is VaultOperationResult.Failure -> return@synchronized res
      }
      if (!isSupportedMode(existingHeader.securityMode)) {
        existingHeader.argon2Parameters.wipeSalt()
        return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
      }
      var vmk: ByteArray? = null
      val newParams = engine.generateArgon2Parameters()
      try {
        vmk = when (val openRes = openPassphraseEnvelopeForMode(existingHeader, currentPassphrase)) {
          is VaultOperationResult.Success -> openRes.value
          is VaultOperationResult.Failure -> return@synchronized openRes
        }

        val newEnvelope = when (
          val sealRes = sealPassphraseEnvelopeForMode(
            vmk = vmk,
            passphrase = newPassphrase,
            vaultId = existingHeader.vaultId,
            securityMode = existingHeader.securityMode,
            parameters = newParams,
          )
        ) {
          is VaultOperationResult.Success -> sealRes.value
          is VaultOperationResult.Failure -> return@synchronized sealRes
        }

        val updatedHeader = VaultHeader(
          formatVersion = existingHeader.formatVersion,
          vaultId = existingHeader.vaultId,
          securityMode = existingHeader.securityMode,
          argon2Parameters = newParams,
          passphraseEnvelope = newEnvelope,
          recoveryEnvelope = existingHeader.recoveryEnvelope,
        )
        writeHeaderFiles(updatedHeader, newPassphrase = true)
        deleteBiometricEnrollment(existingHeader.vaultId)
        recordPassphraseTypedNow()
        VaultOperationResult.Success(Unit)
      } catch (_: IOException) {
        VaultOperationResult.Failure(VaultError.IO_ERROR)
      } finally {
        MemoryWipe.zero(vmk)
        newParams.wipeSalt()
        existingHeader.argon2Parameters.wipeSalt()
      }
    }
  }

  fun loadIndex(session: VaultSession): VaultOperationResult<VaultIndex> = try {
    loadIndexOrThrow(session)
  } catch (_: IllegalStateException) {
    // The vault locked while this was running.
    VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
  }

  private fun loadIndexOrThrow(session: VaultSession): VaultOperationResult<VaultIndex> {
    verifySessionMatchesRepository(session)?.let { err ->
      return VaultOperationResult.Failure(err)
    }
    val main = readIndexFile(session, indexFile)
    if (main is VaultOperationResult.Success ||
      (main is VaultOperationResult.Failure && main.error == VaultError.NEWER_VERSION)
    ) {
      return main
    }
    val copy = readIndexFile(session, indexCopyFile)
    if (copy !is VaultOperationResult.Success) return main
    indexWasRescued = true
    // The copy could be one change behind if the phone stopped between the two writes, so from now
    // on never delete files just because the list does not mention them.
    try {
      if (!keepUnlistedFile.exists()) AtomicFileWriter.writeAtomically(keepUnlistedFile, ByteArray(0))
    } catch (_: IOException) {
      // Without the marker the list must not be repaired, or the next unlock would clean up.
      return copy
    }
    synchronized(indexLock) {
      try {
        AtomicFileWriter.readBounded(indexCopyFile, VaultConstants.MAX_INDEX_FILE_BYTES)
          ?.let { AtomicFileWriter.writeAtomically(indexFile, it) }
      } catch (_: IOException) {
        // Still readable from the copy. Repaired at the next chance.
      }
    }
    return copy
  }

  private fun readIndexFile(session: VaultSession, file: File): VaultOperationResult<VaultIndex> {
    val ciphertext = try {
      AtomicFileWriter.readBounded(file, VaultConstants.MAX_INDEX_FILE_BYTES)
    } catch (_: IOException) {
      null
    } ?: return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)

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
            is CryptoResult.Failure -> VaultOperationResult.Failure(parsed.reason.toVaultFileError())
          }
        } finally {
          MemoryWipe.zero(decrypted.value)
        }
      }
      is CryptoResult.Failure -> VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
  }

  fun saveIndex(session: VaultSession, currentIndex: VaultIndex): VaultOperationResult<VaultIndex> {
    verifySessionMatchesRepository(session)?.let { err ->
      return VaultOperationResult.Failure(err)
    }
    return synchronized(indexLock) {
      writeEncryptedIndex(session, currentIndex, revision = currentIndex.revision + 1L)
    }
  }

  suspend fun listDashboardItemsAsync(session: VaultSession): VaultOperationResult<List<DashboardVaultItem>> =
    withContext(Dispatchers.IO) {
      listDashboardItems(session)
    }

  /** Items in normal use. Items in Trash are listed only by [listTrashedItems]. */
  fun listDashboardItems(session: VaultSession): VaultOperationResult<List<DashboardVaultItem>> =
    listItems(session) { !it.isTrashed }

  fun listTrashedItems(session: VaultSession): VaultOperationResult<List<DashboardVaultItem>> =
    listItems(session) { it.isTrashed }

  private fun listItems(
    session: VaultSession,
    include: (VaultItemMetadata) -> Boolean,
  ): VaultOperationResult<List<DashboardVaultItem>> {
    val index = synchronized(indexLock) {
      when (val res = loadIndex(session)) {
        is VaultOperationResult.Success -> res.value
        is VaultOperationResult.Failure -> return res
      }
    }
    val mapped = index.items.filter(include).map { item ->
      val objectFile = File(objectsDir, item.objectFileName())
      val integrity = when {
        !objectFile.exists() || !objectFile.isFile -> VaultItemIntegrity.MISSING_FILE
        objectFile.length() != item.ciphertextLengthBytes -> VaultItemIntegrity.WRONG_LENGTH
        else -> VaultItemIntegrity.OK
      }
      DashboardVaultItem(metadata = item, integrity = integrity)
    }
    return VaultOperationResult.Success(mapped)
  }

  suspend fun importDocumentStreamAsync(
    session: VaultSession,
    inputStream: InputStream,
    rawDisplayName: String?,
    reportedMimeType: String?,
    isCancelled: () -> Boolean = { false },
    onBytesRead: (Long) -> Unit = {},
    nowEpochMs: Long = System.currentTimeMillis(),
  ): VaultOperationResult<VaultItemMetadata> = withContext(Dispatchers.IO) {
    importDocumentStream(
      session = session,
      inputStream = inputStream,
      rawDisplayName = rawDisplayName,
      reportedMimeType = reportedMimeType,
      isCancelled = isCancelled,
      onBytesRead = onBytesRead,
      nowEpochMs = nowEpochMs,
    )
  }

  /**
   * Streams [inputStream] directly into an encrypted object file (`objects/<id>.partial`),
   * fsyncs, atomically renames to `objects/<id>`, and then saves the encrypted index.
   * Never writes plaintext to disk. On cancel, error, low storage, or lock, deletes any
   * partial file and leaves the index unchanged.
   */
  fun importDocumentStream(
    session: VaultSession,
    inputStream: InputStream,
    rawDisplayName: String?,
    reportedMimeType: String?,
    isCancelled: () -> Boolean = { false },
    onBytesRead: (Long) -> Unit = {},
    nowEpochMs: Long = System.currentTimeMillis(),
  ): VaultOperationResult<VaultItemMetadata> {
    verifySessionMatchesRepository(session)?.let { err ->
      return VaultOperationResult.Failure(err)
    }
    if (isCancelled()) return VaultOperationResult.Failure(VaultError.IMPORT_CANCELLED)

    val sniffBuffer = ByteArray(VaultConstants.IMPORT_SNIFF_BYTES)
    var dek: ByteArray? = null
    var partialFile: File? = null
    var finalFile: File? = null
    var movedFinal = false
    var indexCommitted = false

    return try {
      var sniffLen = 0
      while (sniffLen < sniffBuffer.size) {
        if (!session.isActive) return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
        if (isCancelled()) return VaultOperationResult.Failure(VaultError.IMPORT_CANCELLED)
        val n = inputStream.read(sniffBuffer, sniffLen, sniffBuffer.size - sniffLen)
        if (n == -1) break
        sniffLen += n
      }

      val verifiedType = FileSignatureValidator.verify(
        prefix = sniffBuffer,
        prefixLength = sniffLen,
        reportedMimeType = reportedMimeType,
      ) ?: return VaultOperationResult.Failure(VaultError.UNSUPPORTED_FILE_TYPE)

      if (!objectsDir.exists() && !objectsDir.mkdirs()) {
        return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }

      val usableSpace = objectsDir.usableSpace
      if (usableSpace in 1L..MIN_FREE_BYTES_GUARD) {
        return VaultOperationResult.Failure(VaultError.LOW_STORAGE)
      }

      val objectId = generateUniqueObjectId()
      val objectHex = toHexLower(objectId)
      partialFile = File(objectsDir, "$objectHex${VaultConstants.PARTIAL_SUFFIX}")
      finalFile = File(objectsDir, objectHex)

      dek = engine.generateDek()
      val vaultId = session.copyVaultId()

      val dekWrapContext = AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.DEK_WRAP,
        vaultId = vaultId,
        securityMode = session.securityMode,
        objectId = objectId,
      )
      val wrappedDek = when (val wrapRes = session.useDekWrapKey { key -> engine.wrapDek(key, dek, dekWrapContext) }) {
        is CryptoResult.Success -> wrapRes.value
        is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }

      val streamAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = VaultConstants.FORMAT_VERSION,
          purpose = AdPurpose.FILE_STREAM,
          vaultId = vaultId,
          securityMode = session.securityMode,
          objectId = objectId,
        ),
      )

      val countingInput = VerifiedImportInputStream(
        prefix = sniffBuffer,
        prefixLength = sniffLen,
        delegate = inputStream,
        maxBytes = VaultConstants.MAX_IMPORT_FILE_BYTES,
        enforcePlainTextChunks = verifiedType == SupportedImportType.PLAIN_TEXT,
        isCancelled = isCancelled,
        isSessionActive = { session.isActive },
        onBytesRead = onBytesRead,
      )

      val plaintextBytesRead: Long
      val ciphertextBytesWritten: Long
      FileOutputStream(partialFile).use { fos ->
        val countingOut = CountingNonClosingOutputStream(fos)
        val encResult = engine.encryptStream(
          dek = dek,
          input = countingInput,
          output = countingOut,
          associatedData = streamAd,
        )
        countingInput.abortReason?.let { abort ->
          return VaultOperationResult.Failure(abort.toVaultError())
        }
        plaintextBytesRead = when (encResult) {
          is CryptoResult.Success -> encResult.value
          is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
        fos.flush()
        fos.fd.sync()
        ciphertextBytesWritten = countingOut.bytesWritten
      }

      val expectedCiphertext = engine.expectedStreamCiphertextLength(plaintextBytesRead)
      if (ciphertextBytesWritten != expectedCiphertext || partialFile.length() != expectedCiphertext) {
        return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }

      if (!session.isActive) return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      if (isCancelled()) return VaultOperationResult.Failure(VaultError.IMPORT_CANCELLED)

      val fallbackName = when (verifiedType.itemType) {
        VaultItemType.IMAGE -> "Image"
        VaultItemType.VIDEO -> "Video"
        else -> "Document"
      }
      val sanitizedName = ItemNameSanitizer.sanitize(rawDisplayName, fallbackName)
      val newItem = VaultItemMetadata(
        objectId = objectId,
        wrappedDek = wrappedDek,
        name = sanitizedName,
        type = verifiedType.itemType,
        mimeType = verifiedType.mimeType,
        plaintextSizeBytes = plaintextBytesRead,
        createdAtEpochMs = nowEpochMs,
        updatedAtEpochMs = nowEpochMs,
        ciphertextLengthBytes = ciphertextBytesWritten,
      )

      moveFileAtomically(partialFile, finalFile)
      movedFinal = true

      val commitResult = synchronized(indexLock) {
        if (!session.isActive) return@synchronized VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
        if (isCancelled()) return@synchronized VaultOperationResult.Failure(VaultError.IMPORT_CANCELLED)
        val currentIndex = when (val loadRes = loadIndex(session)) {
          is VaultOperationResult.Success -> loadRes.value
          is VaultOperationResult.Failure -> return@synchronized loadRes
        }
        if (currentIndex.items.size >= VaultConstants.MAX_ITEM_COUNT) {
          return@synchronized VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
        val updatedIndex = currentIndex.copy(items = currentIndex.items + newItem)
        writeEncryptedIndex(session, updatedIndex, revision = currentIndex.revision + 1L)
      }

      when (commitResult) {
        is VaultOperationResult.Success -> {
          indexCommitted = true
          val validIds = commitResult.value.items.map { it.objectFileName() }.toHashSet()
          recordItemUsedAsync(session, newItem.objectFileName(), validIds, nowEpochMs)
          VaultOperationResult.Success(newItem)
        }
        is VaultOperationResult.Failure -> commitResult
      }
    } catch (e: IOException) {
      if (isLikelyLowStorageError(e)) {
        VaultOperationResult.Failure(VaultError.LOW_STORAGE)
      } else {
        VaultOperationResult.Failure(VaultError.IO_ERROR)
      }
    } catch (_: IllegalStateException) {
      VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    } finally {
      MemoryWipe.zero(sniffBuffer)
      MemoryWipe.zero(dek)
      if (!indexCommitted) {
        if (!movedFinal && partialFile?.exists() == true) {
          partialFile.delete()
        }
        if (movedFinal && finalFile?.exists() == true) {
          finalFile.delete()
        }
      }
    }
  }

  suspend fun renameItemAsync(
    session: VaultSession,
    objectIdHex: String,
    newName: String,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): VaultOperationResult<VaultItemMetadata> = withContext(Dispatchers.IO) {
    renameItem(session, objectIdHex, newName, nowEpochMs)
  }

  fun renameItem(
    session: VaultSession,
    objectIdHex: String,
    newName: String,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): VaultOperationResult<VaultItemMetadata> {
    verifySessionMatchesRepository(session)?.let { err ->
      return VaultOperationResult.Failure(err)
    }
    val trimmed = newName.trim()
    if (!ItemNameSanitizer.isValidRename(trimmed)) {
      return VaultOperationResult.Failure(VaultError.INVALID_NAME)
    }
    return synchronized(indexLock) {
      val currentIndex = when (val loadRes = loadIndex(session)) {
        is VaultOperationResult.Success -> loadRes.value
        is VaultOperationResult.Failure -> return@synchronized loadRes
      }
      val targetPos = currentIndex.items.indexOfFirst { it.objectFileName() == objectIdHex }
      if (targetPos == -1) {
        return@synchronized VaultOperationResult.Failure(VaultError.ITEM_NOT_FOUND)
      }
      val existing = currentIndex.items[targetPos]
      val renamed = existing.withDetails(name = trimmed, updatedAtEpochMs = nowEpochMs)
      val nextItems = currentIndex.items.toMutableList().apply { set(targetPos, renamed) }
      when (val saveRes = writeEncryptedIndex(session, currentIndex.copy(items = nextItems), currentIndex.revision + 1L)) {
        is VaultOperationResult.Success -> VaultOperationResult.Success(renamed)
        is VaultOperationResult.Failure -> saveRes
      }
    }
  }

  suspend fun deleteItemAsync(
    session: VaultSession,
    objectIdHex: String,
  ): VaultOperationResult<Unit> = withContext(Dispatchers.IO) {
    deleteItem(session, objectIdHex)
  }

  /**
   * Deletes an item strictly index-first: removes the entry and atomically saves the index,
   * and only then deletes the ciphertext file from `objects/`.
   */
  fun deleteItem(
    session: VaultSession,
    objectIdHex: String,
  ): VaultOperationResult<Unit> {
    verifySessionMatchesRepository(session)?.let { err ->
      return VaultOperationResult.Failure(err)
    }
    val removedItem = synchronized(indexLock) {
      val currentIndex = when (val loadRes = loadIndex(session)) {
        is VaultOperationResult.Success -> loadRes.value
        is VaultOperationResult.Failure -> return@synchronized VaultOperationResult.Failure(loadRes.error)
      }
      val target = currentIndex.items.firstOrNull { it.objectFileName() == objectIdHex }
        ?: return@synchronized VaultOperationResult.Failure(VaultError.ITEM_NOT_FOUND)
      val nextItems = currentIndex.items.filterNot { it.objectFileName() == objectIdHex }
      when (val saveRes = writeEncryptedIndex(session, currentIndex.copy(items = nextItems), currentIndex.revision + 1L)) {
        is VaultOperationResult.Success -> VaultOperationResult.Success(
          target to saveRes.value.items.map { it.objectFileName() }.toHashSet(),
        )
        is VaultOperationResult.Failure -> VaultOperationResult.Failure(saveRes.error)
      }
    }

    return when (removedItem) {
      is VaultOperationResult.Success -> {
        val (target, remainingIds) = removedItem.value
        val file = File(objectsDir, target.objectFileName())
        if (file.exists()) {
          file.delete()
        }
        thumbnailFile(target.objectFileName()).delete()
        pruneUsageAsync(session, remainingIds)
        VaultOperationResult.Success(Unit)
      }
      is VaultOperationResult.Failure -> removedItem
    }
  }

  fun readDecryptedItemBytes(
    session: VaultSession,
    item: VaultItemMetadata,
  ): VaultOperationResult<ByteArray> {
    verifySessionMatchesRepository(session)?.let { err ->
      return VaultOperationResult.Failure(err)
    }
    val objectFile = File(objectsDir, item.objectFileName())
    if (!objectFile.exists() || !objectFile.isFile || objectFile.length() != item.ciphertextLengthBytes) {
      return VaultOperationResult.Failure(VaultError.DAMAGED_ITEM)
    }

    var dek: ByteArray? = null
    return try {
      val vaultId = session.copyVaultId()
      val wrapContext = AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.DEK_WRAP,
        vaultId = vaultId,
        securityMode = session.securityMode,
        objectId = item.objectId,
      )
      dek = when (val unwrapRes = session.useDekWrapKey { key -> engine.unwrapDek(key, item.wrappedDek, wrapContext) }) {
        is CryptoResult.Success -> unwrapRes.value
        is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.DAMAGED_ITEM)
      }

      val streamAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = VaultConstants.FORMAT_VERSION,
          purpose = AdPurpose.FILE_STREAM,
          vaultId = vaultId,
          securityMode = session.securityMode,
          objectId = item.objectId,
        ),
      )

      FileInputStream(objectFile).use { fis ->
        when (val decRes = engine.decryptStream(dek, fis, streamAd)) {
          is CryptoResult.Success -> VaultOperationResult.Success(decRes.value)
          is CryptoResult.Failure -> VaultOperationResult.Failure(VaultError.DAMAGED_ITEM)
        }
      }
    } catch (_: IOException) {
      VaultOperationResult.Failure(VaultError.DAMAGED_ITEM)
    } catch (_: IllegalStateException) {
      VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    } finally {
      MemoryWipe.zero(dek)
    }
  }

  suspend fun readDecryptedItemBytesAsync(
    session: VaultSession,
    item: VaultItemMetadata,
  ): VaultOperationResult<ByteArray> = withContext(Dispatchers.IO) {
    readDecryptedItemBytes(session, item)
  }

  fun findDashboardItemById(
    session: VaultSession,
    objectIdHex: String,
  ): VaultOperationResult<DashboardVaultItem> {
    return when (val listRes = listDashboardItems(session)) {
      is VaultOperationResult.Success -> {
        val found = listRes.value.firstOrNull { it.id == objectIdHex }
        if (found != null) {
          VaultOperationResult.Success(found)
        } else {
          VaultOperationResult.Failure(VaultError.ITEM_NOT_FOUND)
        }
      }
      is VaultOperationResult.Failure -> listRes
    }
  }

  suspend fun verifyPassphraseAsync(passphrase: CharArray): Boolean = withContext(Dispatchers.Default) {
    verifyPassphrase(passphrase)
  }

  suspend fun checkPassphraseAsync(passphrase: CharArray): VaultError? = withContext(Dispatchers.Default) {
    checkPassphrase(passphrase)
  }

  fun verifyPassphrase(passphrase: CharArray): Boolean = checkPassphrase(passphrase) == null

  /**
   * Returns null if [passphrase] opens this vault. Only [VaultError.UNLOCK_FAILED] means it is
   * wrong. Other errors, such as a hardware key problem, say nothing about the passphrase.
   */
  fun checkPassphrase(passphrase: CharArray): VaultError? {
    val header = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return res.error
    }
    var vmk: ByteArray? = null
    return try {
      when (val openRes = openPassphraseEnvelopeForMode(header, passphrase)) {
        is VaultOperationResult.Success -> {
          vmk = openRes.value
          recordPassphraseTypedNow()
          null
        }
        is VaultOperationResult.Failure -> openRes.error
      }
    } finally {
      MemoryWipe.zero(vmk)
      header.argon2Parameters.wipeSalt()
    }
  }

  suspend fun saveNoteAsync(
    session: VaultSession,
    existingObjectIdHex: String?,
    title: String,
    bodyBytes: ByteArray,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): VaultOperationResult<VaultItemMetadata> = withContext(Dispatchers.IO) {
    saveNote(session, existingObjectIdHex, title, bodyBytes, nowEpochMs)
  }

  /**
   * Saves a note as a brand-new encrypted object with a NEW DEK on every save.
   * Order: write `objects/<newId>.partial`, fsync, atomic rename to `objects/<newId>`,
   * atomically update encrypted index (replacing existing entry if editing), and ONLY THEN
   * delete the previous ciphertext object.
   */
  fun saveNote(
    session: VaultSession,
    existingObjectIdHex: String?,
    title: String,
    bodyBytes: ByteArray,
    nowEpochMs: Long = System.currentTimeMillis(),
    syncUsageOnSave: Boolean = false,
    mimeType: String = "text/plain",
  ): VaultOperationResult<VaultItemMetadata> {
    verifySessionMatchesRepository(session)?.let { err ->
      return VaultOperationResult.Failure(err)
    }
    if (bodyBytes.size > VaultConstants.MAX_NOTE_BODY_BYTES) {
      return VaultOperationResult.Failure(VaultError.FILE_TOO_LARGE)
    }

    val safeTitle = ItemNameSanitizer.sanitizeNoteTitle(title, "Untitled note")
    var dek: ByteArray? = null
    var partialFile: File? = null
    var finalFile: File? = null
    var movedFinal = false
    var indexCommitted = false
    var oldObjectIdToDelete: String? = null

    return try {
      if (!objectsDir.exists() && !objectsDir.mkdirs()) {
        return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }
      val usableSpace = objectsDir.usableSpace
      if (usableSpace in 1L..MIN_FREE_BYTES_GUARD) {
        return VaultOperationResult.Failure(VaultError.LOW_STORAGE)
      }

      val newObjectId = generateUniqueObjectId()
      val newObjectHex = toHexLower(newObjectId)
      partialFile = File(objectsDir, "$newObjectHex${VaultConstants.PARTIAL_SUFFIX}")
      finalFile = File(objectsDir, newObjectHex)

      dek = engine.generateDek()
      val vaultId = session.copyVaultId()

      val wrapContext = AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.DEK_WRAP,
        vaultId = vaultId,
        securityMode = session.securityMode,
        objectId = newObjectId,
      )
      val wrappedDek = when (val wrapRes = session.useDekWrapKey { key -> engine.wrapDek(key, dek, wrapContext) }) {
        is CryptoResult.Success -> wrapRes.value
        is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }

      val streamAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = VaultConstants.FORMAT_VERSION,
          purpose = AdPurpose.FILE_STREAM,
          vaultId = vaultId,
          securityMode = session.securityMode,
          objectId = newObjectId,
        ),
      )

      val ciphertextBytesWritten: Long
      val plaintextBytesWritten: Long
      FileOutputStream(partialFile).use { fos ->
        val countingOut = CountingNonClosingOutputStream(fos)
        val encRes = engine.encryptStream(
          dek = dek,
          input = ByteArrayInputStream(bodyBytes),
          output = countingOut,
          associatedData = streamAd,
        )
        plaintextBytesWritten = when (encRes) {
          is CryptoResult.Success -> encRes.value
          is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
        fos.flush()
        fos.fd.sync()
        ciphertextBytesWritten = countingOut.bytesWritten
      }

      val expectedCiphertext = engine.expectedStreamCiphertextLength(plaintextBytesWritten)
      if (ciphertextBytesWritten != expectedCiphertext || partialFile.length() != expectedCiphertext) {
        return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }

      if (!session.isActive) return VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)

      moveFileAtomically(partialFile, finalFile)
      movedFinal = true

      val commitRes = synchronized(indexLock) {
        if (!session.isActive) return@synchronized VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
        val currentIndex = when (val loadRes = loadIndex(session)) {
          is VaultOperationResult.Success -> loadRes.value
          is VaultOperationResult.Failure -> return@synchronized loadRes
        }

        val existingIdx = if (existingObjectIdHex != null) {
          currentIndex.items.indexOfFirst { it.objectFileName() == existingObjectIdHex }
        } else {
          -1
        }
        val createdAt = if (existingIdx >= 0) {
          currentIndex.items[existingIdx].createdAtEpochMs
        } else {
          nowEpochMs
        }

        val newItem = VaultItemMetadata(
          objectId = newObjectId,
          wrappedDek = wrappedDek,
          name = safeTitle,
          type = VaultItemType.NOTE,
          mimeType = mimeType,
          plaintextSizeBytes = plaintextBytesWritten,
          createdAtEpochMs = createdAt,
          updatedAtEpochMs = nowEpochMs,
          ciphertextLengthBytes = ciphertextBytesWritten,
          folder = currentIndex.items.getOrNull(existingIdx)?.folder.orEmpty(),
          isFavourite = currentIndex.items.getOrNull(existingIdx)?.isFavourite ?: false,
          isPinned = currentIndex.items.getOrNull(existingIdx)?.isPinned ?: false,
        )

        val nextItems = currentIndex.items.toMutableList()
        if (existingIdx >= 0) {
          oldObjectIdToDelete = currentIndex.items[existingIdx].objectFileName()
          nextItems[existingIdx] = newItem
        } else {
          if (nextItems.size >= VaultConstants.MAX_ITEM_COUNT) {
            return@synchronized VaultOperationResult.Failure(VaultError.IO_ERROR)
          }
          nextItems.add(newItem)
        }

        when (val writeRes = writeEncryptedIndex(session, currentIndex.copy(items = nextItems), currentIndex.revision + 1L)) {
          is VaultOperationResult.Success -> VaultOperationResult.Success(
            newItem to writeRes.value.items.map { it.objectFileName() }.toHashSet(),
          )
          is VaultOperationResult.Failure -> writeRes
        }
      }

      when (commitRes) {
        is VaultOperationResult.Success -> {
          val (savedNewItem, validIds) = commitRes.value
          indexCommitted = true
          // Only delete the old object AFTER the index pointing to the new object is saved.
          oldObjectIdToDelete?.let { oldId ->
            if (oldId != newObjectHex) {
              val oldFile = File(objectsDir, oldId)
              if (oldFile.exists()) {
                oldFile.delete()
              }
            }
          }
          if (syncUsageOnSave) {
            moveItemUsageSync(
              session = session,
              oldObjectIdHex = oldObjectIdToDelete,
              newObjectIdHex = newObjectHex,
              validItemIds = validIds,
              nowEpochMs = nowEpochMs,
            )
          } else {
            moveItemUsageAsync(
              session = session,
              oldObjectIdHex = oldObjectIdToDelete,
              newObjectIdHex = newObjectHex,
              validItemIds = validIds,
              nowEpochMs = nowEpochMs,
            )
          }
          VaultOperationResult.Success(savedNewItem)
        }
        is VaultOperationResult.Failure -> commitRes
      }
    } catch (e: IOException) {
      if (isLikelyLowStorageError(e)) {
        VaultOperationResult.Failure(VaultError.LOW_STORAGE)
      } else {
        VaultOperationResult.Failure(VaultError.IO_ERROR)
      }
    } catch (_: IllegalStateException) {
      VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    } finally {
      MemoryWipe.zero(dek)
      if (!indexCommitted) {
        if (!movedFinal && partialFile?.exists() == true) {
          partialFile.delete()
        }
        if (movedFinal && finalFile?.exists() == true) {
          finalFile.delete()
        }
      }
    }
  }

  /**
   * Fully decrypts and verifies [item] in memory before writing to [outputStream].
   * Always wipes the temporary plaintext buffer in `finally`.
   */
  suspend fun writeVerifiedExportAsync(
    session: VaultSession,
    item: VaultItemMetadata,
    outputStream: OutputStream,
  ): VaultOperationResult<Unit> = withContext(Dispatchers.IO) {
    verifySessionMatchesRepository(session)?.let { err ->
      return@withContext VaultOperationResult.Failure(err)
    }
    val decrypted = when (val res = readDecryptedItemBytes(session, item)) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return@withContext res
    }
    try {
      outputStream.write(decrypted)
      outputStream.flush()
      VaultOperationResult.Success(Unit)
    } catch (e: IOException) {
      if (isLikelyLowStorageError(e)) {
        VaultOperationResult.Failure(VaultError.LOW_STORAGE)
      } else {
        VaultOperationResult.Failure(VaultError.IO_ERROR)
      }
    } finally {
      MemoryWipe.zero(decrypted)
    }
  }

  private fun loadIndexAndCleanUp(session: VaultSession): VaultOperationResult<VaultIndex> =
    // One lock for both steps, so a save that is just finishing can never lose its new file.
    synchronized(indexLock) {
      loadIndex(session).also {
        if (it is VaultOperationResult.Success) {
          if (!indexWasRescued) {
            cleanupOrphanFiles(it.value)
            copyIndexFile()
          }
        }
      }
    }

  /**
   * Removes leftover `.partial` files and ciphertext files that are not listed in the verified index.
   * Referenced files with wrong lengths are kept so the dashboard can mark them as damaged.
   */
  fun cleanupOrphanFiles(verifiedIndex: VaultIndex) {
    if (!objectsDir.exists() || !objectsDir.isDirectory) return
    val validNames = verifiedIndex.items.map { it.objectFileName() }.toHashSet()
    val files = objectsDir.listFiles() ?: return
    val keepUnlisted = indexWasRescued || keepUnlistedFile.exists()
    for (file in files) {
      if (!file.isFile) continue
      val name = file.name
      if (name.endsWith(VaultConstants.PARTIAL_SUFFIX) || (!keepUnlisted && !validNames.contains(name))) {
        file.delete()
      }
    }
    thumbsDir.listFiles()?.forEach { file ->
      if (file.isFile && file.name !in validNames) file.delete()
    }
  }

  /** Keeps the second copy of the item list identical to the main one. Never fails the caller. */
  private fun copyIndexFile() {
    val main: ByteArray?
    val copy: ByteArray?
    try {
      main = AtomicFileWriter.readBounded(indexFile, VaultConstants.MAX_INDEX_FILE_BYTES)
      copy = AtomicFileWriter.readBounded(indexCopyFile, VaultConstants.MAX_INDEX_FILE_BYTES)
    } catch (_: IOException) {
      return
    }
    if (main == null || (copy != null && copy.contentEquals(main))) return
    try {
      AtomicFileWriter.writeAtomically(indexCopyFile, main)
    } catch (_: IOException) {
      // An out-of-date copy could bring back deleted entries, so having none is better.
      indexCopyFile.delete()
    }
  }

  private val thumbsDir: File get() = File(vaultDir, VaultConstants.THUMBS_DIR_NAME)

  private fun thumbnailFile(objectIdHex: String): File = File(thumbsDir, objectIdHex)

  /** Applies [change] to the newest index and saves it atomically. [change] may return an error. */
  internal fun updateIndex(
    session: VaultSession,
    change: (VaultIndex) -> VaultOperationResult<VaultIndex>,
  ): VaultOperationResult<VaultIndex> {
    verifySessionMatchesRepository(session)?.let { return VaultOperationResult.Failure(it) }
    return try {
      synchronized(indexLock) {
        val current = when (val loaded = loadIndex(session)) {
          is VaultOperationResult.Success -> loaded.value
          is VaultOperationResult.Failure -> return@synchronized loaded
        }
        when (val changed = change(current)) {
          is VaultOperationResult.Success ->
            if (changed.value === current) {
              changed
            } else {
              writeEncryptedIndex(session, changed.value, current.revision + 1L)
            }
          is VaultOperationResult.Failure -> changed
        }
      }
    } catch (_: IllegalStateException) {
      VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    }
  }

  /** Removes entries index-first, then deletes their ciphertext and preview files. */
  internal fun removePermanently(
    session: VaultSession,
    select: (VaultItemMetadata) -> Boolean,
  ): VaultOperationResult<Int> {
    var removed: List<VaultItemMetadata> = emptyList()
    val result = updateIndex(session) { index ->
      removed = index.items.filter(select)
      VaultOperationResult.Success(
        if (removed.isEmpty()) index else index.copy(items = index.items.filterNot(select)),
      )
    }
    return when (result) {
      is VaultOperationResult.Success -> {
        for (item in removed) {
          File(objectsDir, item.objectFileName()).delete()
          thumbnailFile(item.objectFileName()).delete()
        }
        if (removed.isNotEmpty()) {
          pruneUsageAsync(session, result.value.items.map { it.objectFileName() }.toHashSet())
        }
        VaultOperationResult.Success(removed.size)
      }
      is VaultOperationResult.Failure -> result
    }
  }

  /**
   * Encrypts [plaintext] as a new object with a new key, then adds it to the index. Used for items
   * that already are in memory: camera captures, shared text, and items moved from the other vault.
   */
  internal fun addItemFromMemory(
    session: VaultSession,
    plaintext: ByteArray,
    name: String,
    type: VaultItemType,
    mimeType: String,
    createdAtEpochMs: Long,
    updatedAtEpochMs: Long,
    isFavourite: Boolean = false,
    isPinned: Boolean = false,
    folder: String = "",
  ): VaultOperationResult<VaultItemMetadata> {
    verifySessionMatchesRepository(session)?.let { return VaultOperationResult.Failure(it) }
    if (plaintext.size > VaultConstants.MAX_IMPORT_FILE_BYTES) {
      return VaultOperationResult.Failure(VaultError.FILE_TOO_LARGE)
    }
    var dek: ByteArray? = null
    var partial: File? = null
    var final: File? = null
    var committed = false
    return try {
      if (!objectsDir.exists() && !objectsDir.mkdirs()) return VaultOperationResult.Failure(VaultError.IO_ERROR)
      if (objectsDir.usableSpace in 1L..(MIN_FREE_BYTES_GUARD + plaintext.size)) {
        return VaultOperationResult.Failure(VaultError.LOW_STORAGE)
      }
      val objectId = generateUniqueObjectId()
      val hex = toHexLower(objectId)
      val partialFile = File(objectsDir, "$hex${VaultConstants.PARTIAL_SUFFIX}").also { partial = it }
      val finalFile = File(objectsDir, hex)
      val key = engine.generateDek().also { dek = it }
      val vaultId = session.copyVaultId()
      fun context(purpose: AdPurpose) = AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = purpose,
        vaultId = vaultId,
        securityMode = session.securityMode,
        objectId = objectId,
      )
      val wrapped = when (val res = session.useDekWrapKey { engine.wrapDek(it, key, context(AdPurpose.DEK_WRAP)) }) {
        is CryptoResult.Success -> res.value
        is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.IO_ERROR)
      }
      FileOutputStream(partialFile).use { fos ->
        val out = CountingNonClosingOutputStream(fos)
        val encrypted = engine.encryptStream(
          dek = key,
          input = ByteArrayInputStream(plaintext),
          output = out,
          associatedData = AssociatedDataBuilder.build(context(AdPurpose.FILE_STREAM)),
        )
        if (encrypted !is CryptoResult.Success) return VaultOperationResult.Failure(VaultError.IO_ERROR)
        fos.flush()
        fos.fd.sync()
      }
      val expected = engine.expectedStreamCiphertextLength(plaintext.size.toLong())
      if (partialFile.length() != expected) return VaultOperationResult.Failure(VaultError.IO_ERROR)

      moveFileAtomically(partialFile, finalFile)
      final = finalFile
      val item = VaultItemMetadata(
        objectId = objectId,
        wrappedDek = wrapped,
        name = name,
        type = type,
        mimeType = mimeType,
        plaintextSizeBytes = plaintext.size.toLong(),
        createdAtEpochMs = createdAtEpochMs,
        updatedAtEpochMs = updatedAtEpochMs,
        ciphertextLengthBytes = expected,
        isFavourite = isFavourite,
        isPinned = isPinned,
      )
      val saved = updateIndex(session) { index ->
        if (index.items.size >= VaultConstants.MAX_ITEM_COUNT) {
          VaultOperationResult.Failure(VaultError.VAULT_FULL)
        } else {
          val placed = if (folder in index.folders) item.withDetails(folder = folder) else item
          VaultOperationResult.Success(index.copy(items = index.items + placed))
        }
      }
      when (saved) {
        is VaultOperationResult.Success -> {
          committed = true
          VaultOperationResult.Success(saved.value.items.last())
        }
        is VaultOperationResult.Failure -> saved
      }
    } catch (e: IOException) {
      VaultOperationResult.Failure(if (isLikelyLowStorageError(e)) VaultError.LOW_STORAGE else VaultError.IO_ERROR)
    } catch (_: IllegalStateException) {
      VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    } finally {
      MemoryWipe.zero(dek)
      partial?.delete()
      if (!committed) final?.delete()
    }
  }

  private fun thumbnailAd(session: VaultSession, item: VaultItemMetadata): ByteArray =
    AssociatedDataBuilder.build(
      AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.THUMBNAIL,
        vaultId = session.copyVaultId(),
        securityMode = session.securityMode,
        objectId = item.objectId,
      ),
    )

  /** Best effort: returns null if the preview is missing or cannot be verified. */
  internal fun readThumbnail(session: VaultSession, item: VaultItemMetadata): ByteArray? {
    if (verifySessionMatchesRepository(session) != null) return null
    return try {
      val file = thumbnailFile(item.objectFileName())
      if (!file.isFile) return null
      val encrypted = AtomicFileWriter.readBounded(file, VaultConstants.MAX_THUMBNAIL_FILE_BYTES) ?: return null
      val ad = thumbnailAd(session, item)
      when (val res = session.useIndexKey { engine.decryptSmall(it, encrypted, ad) }) {
        is CryptoResult.Success -> res.value
        is CryptoResult.Failure -> null
      }
    } catch (_: IOException) {
      null
    } catch (_: IllegalStateException) {
      null
    }
  }

  /** Best effort: previews can always be made again from the encrypted item. */
  internal fun writeThumbnail(session: VaultSession, item: VaultItemMetadata, preview: ByteArray) {
    if (verifySessionMatchesRepository(session) != null) return
    try {
      if (!thumbsDir.exists() && !thumbsDir.mkdirs()) return
      val ad = thumbnailAd(session, item)
      val encrypted = session.useIndexKey { engine.encryptSmall(it, preview, ad) }
      if (encrypted.size > VaultConstants.MAX_THUMBNAIL_FILE_BYTES) return
      AtomicFileWriter.writeAtomically(thumbnailFile(item.objectFileName()), encrypted)
    } catch (_: IOException) {
      // The list falls back to a plain icon.
    } catch (_: IllegalStateException) {
      // The vault locked.
    }
  }

  internal fun thumbnailFileForTest(objectIdHex: String): File = thumbnailFile(objectIdHex)

  fun formatRecoveryGroups(codeChars: CharArray): List<String> =
    engine.formatRecoveryCodeGroups(codeChars)

  fun normalizeRecoveryGroup(groupInput: CharArray): CharArray? =
    engine.normalizeRecoveryGroup(groupInput)

  fun vaultDirForBackup(): File = vaultDir

  class PendingRecoveryRotation internal constructor(
    val recoveryCodeChars: CharArray,
    internal val newRecoveryEnvelope: com.aegisvault.app.crypto.RecoveryEnvelope,
  ) {
    fun wipe() {
      MemoryWipe.zero(recoveryCodeChars)
    }
  }

  suspend fun prepareRecoveryCodeRotationAsync(
    currentPassphrase: CharArray,
  ): VaultOperationResult<PendingRecoveryRotation> = withContext(Dispatchers.Default) {
    prepareRecoveryCodeRotation(currentPassphrase)
  }

  /**
   * Verifies [currentPassphrase] and generates a staged recovery envelope in memory WITHOUT
   * modifying `filesDir/vault/header`. Commit only after the user confirms the new code.
   */
  fun prepareRecoveryCodeRotation(
    currentPassphrase: CharArray,
  ): VaultOperationResult<PendingRecoveryRotation> {
    val existingHeader = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return res
    }
    if (!isSupportedMode(existingHeader.securityMode)) {
      existingHeader.argon2Parameters.wipeSalt()
      return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
    var vmk: ByteArray? = null
    val newCode = engine.generateRecoveryCode()
    var newSecret: ByteArray? = null
    return try {
      vmk = when (val openRes = openPassphraseEnvelopeForMode(existingHeader, currentPassphrase)) {
        is VaultOperationResult.Success -> openRes.value
        is VaultOperationResult.Failure -> {
          MemoryWipe.zero(newCode)
          return openRes
        }
      }
      newSecret = when (val dec = engine.decodeAndVerifyRecoveryCode(newCode)) {
        is CryptoResult.Success -> dec.value
        is CryptoResult.Failure -> {
          MemoryWipe.zero(newCode)
          return VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }
      val newRecoveryEnvelope = when (
        val sealRes = engine.sealVmkWithRecoveryCode(
          vmk = vmk,
          recoverySecret = newSecret,
          vaultId = existingHeader.vaultId,
          securityMode = existingHeader.securityMode,
        )
      ) {
        is CryptoResult.Success -> sealRes.value
        is CryptoResult.Failure -> {
          MemoryWipe.zero(newCode)
          return VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }
      VaultOperationResult.Success(
        PendingRecoveryRotation(
          recoveryCodeChars = newCode,
          newRecoveryEnvelope = newRecoveryEnvelope,
        ),
      )
    } finally {
      MemoryWipe.zero(vmk)
      MemoryWipe.zero(newSecret)
      existingHeader.argon2Parameters.wipeSalt()
    }
  }

  suspend fun commitRecoveryCodeRotationAsync(
    session: VaultSession,
    pending: PendingRecoveryRotation,
  ): VaultOperationResult<Unit> = withContext(Dispatchers.IO) {
    commitRecoveryCodeRotation(session, pending)
  }

  /**
   * Atomically replaces only the recovery envelope in `filesDir/vault/header`, preserving any
   * concurrent passphrase updates via [headerLock]. Fails closed if [session] is locked.
   */
  fun commitRecoveryCodeRotation(
    session: VaultSession,
    pending: PendingRecoveryRotation,
  ): VaultOperationResult<Unit> = synchronized(headerLock) {
    if (!session.isActive) return@synchronized VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    val existingHeader = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return@synchronized res
    }
    try {
      val sessionVaultId = try {
        session.copyVaultId()
      } catch (_: IllegalStateException) {
        return@synchronized VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      }
      val sessionMatches = try {
        MessageDigest.isEqual(sessionVaultId, existingHeader.vaultId) &&
          session.securityMode == existingHeader.securityMode
      } finally {
        MemoryWipe.zero(sessionVaultId)
      }
      if (!sessionMatches) {
        return@synchronized VaultOperationResult.Failure(VaultError.SESSION_VAULT_MISMATCH)
      }
      if (!isSupportedMode(existingHeader.securityMode) ||
        !pending.newRecoveryEnvelope.vaultId.contentEquals(existingHeader.vaultId) ||
        pending.newRecoveryEnvelope.securityMode != existingHeader.securityMode
      ) {
        return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
      }
      val updatedHeader = VaultHeader(
        formatVersion = existingHeader.formatVersion,
        vaultId = existingHeader.vaultId,
        securityMode = existingHeader.securityMode,
        argon2Parameters = existingHeader.argon2Parameters,
        passphraseEnvelope = existingHeader.passphraseEnvelope,
        recoveryEnvelope = pending.newRecoveryEnvelope,
      )
      writeHeaderFiles(updatedHeader, newPassphrase = false)
      VaultOperationResult.Success(Unit)
    } catch (_: IOException) {
      VaultOperationResult.Failure(VaultError.IO_ERROR)
    } finally {
      existingHeader.argon2Parameters.wipeSalt()
    }
  }

  suspend fun rotateRecoveryCodeAsync(currentPassphrase: CharArray): VaultOperationResult<CharArray> =
    withContext(Dispatchers.Default) {
      rotateRecoveryCode(currentPassphrase)
    }

  /**
   * Requires the current vault passphrase, generates a brand-new recovery code and envelope for
   * the SAME VMK, and atomically updates `filesDir/vault/header`.
   * Old backups continue to open with the previous recovery code.
   */
  fun rotateRecoveryCode(currentPassphrase: CharArray): VaultOperationResult<CharArray> = synchronized(headerLock) {
    val existingHeader = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return@synchronized res
    }
    if (!isSupportedMode(existingHeader.securityMode)) {
      existingHeader.argon2Parameters.wipeSalt()
      return@synchronized VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
    var vmk: ByteArray? = null
    val newCode = engine.generateRecoveryCode()
    var newSecret: ByteArray? = null
    try {
      vmk = when (val openRes = openPassphraseEnvelopeForMode(existingHeader, currentPassphrase)) {
        is VaultOperationResult.Success -> openRes.value
        is VaultOperationResult.Failure -> {
          MemoryWipe.zero(newCode)
          return@synchronized openRes
        }
      }
      newSecret = when (val dec = engine.decodeAndVerifyRecoveryCode(newCode)) {
        is CryptoResult.Success -> dec.value
        is CryptoResult.Failure -> {
          MemoryWipe.zero(newCode)
          return@synchronized VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }
      val newRecoveryEnvelope = when (
        val sealRes = engine.sealVmkWithRecoveryCode(
          vmk = vmk,
          recoverySecret = newSecret,
          vaultId = existingHeader.vaultId,
          securityMode = existingHeader.securityMode,
        )
      ) {
        is CryptoResult.Success -> sealRes.value
        is CryptoResult.Failure -> {
          MemoryWipe.zero(newCode)
          return@synchronized VaultOperationResult.Failure(VaultError.IO_ERROR)
        }
      }
      val updatedHeader = VaultHeader(
        formatVersion = existingHeader.formatVersion,
        vaultId = existingHeader.vaultId,
        securityMode = existingHeader.securityMode,
        argon2Parameters = existingHeader.argon2Parameters,
        passphraseEnvelope = existingHeader.passphraseEnvelope,
        recoveryEnvelope = newRecoveryEnvelope,
      )
      writeHeaderFiles(updatedHeader, newPassphrase = false)
      VaultOperationResult.Success(newCode)
    } catch (_: IOException) {
      MemoryWipe.zero(newCode)
      VaultOperationResult.Failure(VaultError.IO_ERROR)
    } finally {
      MemoryWipe.zero(vmk)
      MemoryWipe.zero(newSecret)
      existingHeader.argon2Parameters.wipeSalt()
    }
  }

  fun readHeaderForInspection(): VaultOperationResult<VaultHeader> = readAndParseHeader()

  fun headerFileForTest(): File = headerFile

  fun indexFileForTest(): File = indexFile

  fun objectsDirForTest(): File = objectsDir

  private fun generateUniqueObjectId(): ByteArray {
    repeat(16) {
      val candidate = engine.generateRandomBytes(VaultConstants.OBJECT_ID_BYTES)
      val hex = toHexLower(candidate)
      val exists = File(objectsDir, hex).exists() || File(objectsDir, "$hex${VaultConstants.PARTIAL_SUFFIX}").exists()
      if (!exists) return candidate
    }
    throw IOException("Could not allocate unique object ID.")
  }

  private fun moveFileAtomically(source: File, target: File) {
    try {
      Files.move(
        source.toPath(),
        target.toPath(),
        StandardCopyOption.REPLACE_EXISTING,
        StandardCopyOption.ATOMIC_MOVE,
      )
    } catch (_: AtomicMoveNotSupportedException) {
      Files.move(
        source.toPath(),
        target.toPath(),
        StandardCopyOption.REPLACE_EXISTING,
      )
    }
  }

  private fun toHexLower(bytes: ByteArray): String {
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) {
      val v = b.toInt() and 0xFF
      sb.append(HEX_CHARS[v ushr 4])
      sb.append(HEX_CHARS[v and 0x0F])
    }
    return sb.toString()
  }

  private fun StreamAbortReason.toVaultError(): VaultError = when (this) {
    StreamAbortReason.CANCELLED -> VaultError.IMPORT_CANCELLED
    StreamAbortReason.VAULT_LOCKED -> VaultError.UNLOCK_FAILED
    StreamAbortReason.FILE_TOO_LARGE -> VaultError.FILE_TOO_LARGE
    StreamAbortReason.UNSUPPORTED_TYPE -> VaultError.UNSUPPORTED_FILE_TYPE
    StreamAbortReason.LOW_STORAGE -> VaultError.LOW_STORAGE
  }

  private companion object {
    const val HEX_CHARS = "0123456789abcdef"
    const val MIN_FREE_BYTES_GUARD = 64L * 1024L
  }

  internal fun writeEncryptedIndex(
    session: VaultSession,
    index: VaultIndex,
    revision: Long,
  ): VaultOperationResult<VaultIndex> {
    val updated = index.copy(revision = revision)
    val encoded = try {
      updated.encode()
    } catch (_: IllegalArgumentException) {
      return VaultOperationResult.Failure(VaultError.VAULT_FULL)
    }
    return try {
      val indexAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = VaultConstants.FORMAT_VERSION,
          purpose = AdPurpose.INDEX,
          vaultId = session.copyVaultId(),
          securityMode = session.securityMode,
        ),
      )
      val encrypted = session.useIndexKey { key ->
        engine.encryptSmall(key, encoded, indexAd)
      }
      // Refuse to write an index that loadIndex() would reject on next unlock.
      if (encrypted.size > VaultConstants.MAX_INDEX_FILE_BYTES) {
        return VaultOperationResult.Failure(VaultError.VAULT_FULL)
      }
      AtomicFileWriter.writeAtomically(indexFile, encrypted)
      try {
        AtomicFileWriter.writeAtomically(indexCopyFile, encrypted)
      } catch (_: IOException) {
        indexCopyFile.delete()
      }
      VaultOperationResult.Success(updated)
    } catch (_: IOException) {
      VaultOperationResult.Failure(VaultError.IO_ERROR)
    } catch (_: IllegalStateException) {
      // The vault locked while this was running.
      VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
    } finally {
      MemoryWipe.zero(encoded)
    }
  }

  suspend fun loadUsageAsync(session: VaultSession): Map<String, Long> =
    withContext(Dispatchers.IO) {
      loadUsage(session)
    }

  /**
   * Best-effort read of `<vaultDir>/usage`. Returns an empty map if missing, corrupted,
   * oversized, encrypted for another vault/purpose, or if the session is invalid.
   * Never throws and never treats the vault as damaged.
   */
  fun loadUsage(session: VaultSession): Map<String, Long> = synchronized(usageLock) {
    loadUsageLocked(session)
  }

  private fun loadUsageLocked(session: VaultSession): Map<String, Long> {
    if (!session.isActive || verifySessionMatchesRepository(session) != null) return emptyMap()
    val file = usageFile
    if (!file.exists() || !file.isFile) return emptyMap()
    val fileLen = file.length()
    if (fileLen <= 0L || fileLen > VaultConstants.MAX_USAGE_FILE_BYTES.toLong()) return emptyMap()
    val encrypted = try {
      file.readBytes()
    } catch (_: IOException) {
      return emptyMap()
    }
    var plaintext: ByteArray? = null
    return try {
      val usageAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = VaultConstants.FORMAT_VERSION,
          purpose = AdPurpose.USAGE,
          vaultId = session.copyVaultId(),
          securityMode = session.securityMode,
        ),
      )
      val decRes = session.useIndexKey { key ->
        engine.decryptSmall(key, encrypted, usageAd)
      }
      plaintext = when (decRes) {
        is CryptoResult.Success -> decRes.value
        is CryptoResult.Failure -> return emptyMap()
      }
      when (val decoded = VaultUsage.decode(plaintext)) {
        is CryptoResult.Success -> decoded.value.entries
        is CryptoResult.Failure -> emptyMap()
      }
    } catch (_: IllegalStateException) {
      emptyMap()
    } catch (_: IllegalArgumentException) {
      emptyMap()
    } finally {
      MemoryWipe.zero(plaintext)
    }
  }

  fun recordItemUsedAsync(
    session: VaultSession,
    objectIdHex: String,
    validItemIds: Set<String>? = null,
    nowEpochMs: Long = System.currentTimeMillis(),
  ) {
    if (!session.isActive || verifySessionMatchesRepository(session) != null) return
    val sanitizedTime = nowEpochMs.coerceAtLeast(0L)
    usageExecutor.execute {
      synchronized(usageLock) {
        if (!session.isActive || verifySessionMatchesRepository(session) != null) return@synchronized
        val current = LinkedHashMap(loadUsageLocked(session))
        if (validItemIds != null) {
          current.keys.retainAll(validItemIds)
        }
        if (validItemIds == null || objectIdHex in validItemIds) {
          current[objectIdHex] = sanitizedTime
        }
        writeEncryptedUsageLocked(session, current)
      }
    }
  }

  fun moveItemUsageAsync(
    session: VaultSession,
    oldObjectIdHex: String?,
    newObjectIdHex: String,
    validItemIds: Set<String>? = null,
    nowEpochMs: Long = System.currentTimeMillis(),
  ) {
    if (!session.isActive || verifySessionMatchesRepository(session) != null) return
    val sanitizedTime = nowEpochMs.coerceAtLeast(0L)
    usageExecutor.execute {
      synchronized(usageLock) {
        if (!session.isActive || verifySessionMatchesRepository(session) != null) return@synchronized
        val current = LinkedHashMap(loadUsageLocked(session))
        val previousTime = if (oldObjectIdHex != null && oldObjectIdHex != newObjectIdHex) {
          current.remove(oldObjectIdHex)
        } else {
          current[newObjectIdHex]
        }
        if (validItemIds != null) {
          current.keys.retainAll(validItemIds)
        }
        if (validItemIds == null || newObjectIdHex in validItemIds) {
          current[newObjectIdHex] = maxOf(previousTime ?: 0L, sanitizedTime)
        }
        writeEncryptedUsageLocked(session, current)
      }
    }
  }

  internal fun moveItemUsageSync(
    session: VaultSession,
    oldObjectIdHex: String?,
    newObjectIdHex: String,
    validItemIds: Set<String>? = null,
    nowEpochMs: Long = System.currentTimeMillis(),
  ): Boolean {
    return try {
      if (!session.isActive || verifySessionMatchesRepository(session) != null) return false
      val sanitizedTime = nowEpochMs.coerceAtLeast(0L)
      synchronized(usageLock) {
        if (!session.isActive || verifySessionMatchesRepository(session) != null) return@synchronized false
        val current = LinkedHashMap(loadUsageLocked(session))
        val previousTime = if (oldObjectIdHex != null && oldObjectIdHex != newObjectIdHex) {
          current.remove(oldObjectIdHex)
        } else {
          current[newObjectIdHex]
        }
        if (validItemIds != null) {
          current.keys.retainAll(validItemIds)
        }
        if (validItemIds == null || newObjectIdHex in validItemIds) {
          current[newObjectIdHex] = maxOf(previousTime ?: 0L, sanitizedTime)
        }
        writeEncryptedUsageLocked(session, current)
      }
    } catch (_: Exception) {
      false
    }
  }

  fun pruneUsageAsync(session: VaultSession, validItemIds: Set<String>) {
    if (!session.isActive || verifySessionMatchesRepository(session) != null) return
    usageExecutor.execute {
      synchronized(usageLock) {
        if (!session.isActive || verifySessionMatchesRepository(session) != null) return@synchronized
        val current = LinkedHashMap(loadUsageLocked(session))
        val removed = current.keys.retainAll(validItemIds)
        if (removed) {
          writeEncryptedUsageLocked(session, current)
        }
      }
    }
  }

  internal fun writeEncryptedUsageLocked(
    session: VaultSession,
    entries: Map<String, Long>,
  ): Boolean {
    if (!session.isActive || verifySessionMatchesRepository(session) != null) return false
    var encoded: ByteArray? = null
    return try {
      val payload = VaultUsage(entries = entries)
      encoded = payload.encode()
      val usageAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = VaultConstants.FORMAT_VERSION,
          purpose = AdPurpose.USAGE,
          vaultId = session.copyVaultId(),
          securityMode = session.securityMode,
        ),
      )
      val encrypted = session.useIndexKey { key ->
        engine.encryptSmall(key, encoded, usageAd)
      }
      if (encrypted.size > VaultConstants.MAX_USAGE_FILE_BYTES) {
        return false
      }
      AtomicFileWriter.writeAtomically(usageFile, encrypted)
      true
    } catch (_: IOException) {
      false
    } catch (_: IllegalArgumentException) {
      false
    } catch (_: IllegalStateException) {
      false
    } finally {
      MemoryWipe.zero(encoded)
    }
  }

  internal fun usageFileForTest(): File = usageFile

  internal fun flushPendingUsageWritesForTest() {
    usageExecutor.submit {}.get(5, java.util.concurrent.TimeUnit.SECONDS)
  }

  fun measureHardwareSecurityLevel(vaultId: ByteArray): HardwareSecurityLevel =
    fortressKeyProvider.measureKeyLevel(vaultId)

  fun checkHardwareSecurityLevel(vaultId: ByteArray): HardwareLevelCheckResult =
    fortressKeyProvider.checkKeyLevel(vaultId)

  internal fun hasFortressKey(vaultId: ByteArray): Boolean = fortressKeyProvider.hasKey(vaultId)

  internal fun deleteFortressKey(vaultId: ByteArray) = fortressKeyProvider.deleteKey(vaultId)

  private fun isSupportedMode(mode: SecurityMode): Boolean =
    mode == SecurityMode.STANDARD || mode == SecurityMode.HARDWARE_BOUND

  private fun sealPassphraseEnvelopeForMode(
    vmk: ByteArray,
    passphrase: CharArray,
    vaultId: ByteArray,
    securityMode: SecurityMode,
    parameters: Argon2Parameters,
  ): VaultOperationResult<PassphraseEnvelope> {
    if (!isSupportedMode(securityMode)) {
      return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
    val innerEnvelope = when (
      val innerRes = engine.sealVmkWithPassphrase(
        vmk = vmk,
        passphrase = passphrase,
        vaultId = vaultId,
        securityMode = securityMode,
        parameters = parameters,
      )
    ) {
      is CryptoResult.Success -> innerRes.value
      is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.IO_ERROR)
    }
    if (securityMode == SecurityMode.STANDARD) {
      return VaultOperationResult.Success(innerEnvelope)
    }
    val innerEncoded = innerEnvelope.encode()
    return try {
      val outerAd = AndroidFortressKeyProvider.buildFortressOuterAd(
        formatVersion = CryptoConstants.FORMAT_VERSION,
        vaultId = vaultId,
        securityMode = SecurityMode.HARDWARE_BOUND,
        argon2Parameters = parameters,
      )
      val outerBytes = when (val encRes = fortressKeyProvider.encryptOuter(vaultId, innerEncoded, outerAd)) {
        is FortressCryptoResult.Success -> encRes.value
        is FortressCryptoResult.TemporaryFailure -> {
          return VaultOperationResult.Failure(VaultError.HARDWARE_KEY_TEMPORARY_ERROR)
        }
        is FortressCryptoResult.HardwareUnavailable,
        FortressCryptoResult.KeyMissing,
        FortressCryptoResult.KeyInvalidated,
        -> return VaultOperationResult.Failure(VaultError.FORTRESS_HARDWARE_UNAVAILABLE)
        FortressCryptoResult.AuthenticationFailed -> return VaultOperationResult.Failure(VaultError.HARDWARE_KEY_MISMATCH)
      }
      VaultOperationResult.Success(
        PassphraseEnvelope(
          formatVersion = CryptoConstants.FORMAT_VERSION,
          vaultId = vaultId,
          securityMode = SecurityMode.HARDWARE_BOUND,
          argon2Parameters = parameters,
          ciphertext = outerBytes,
        ),
      )
    } finally {
      MemoryWipe.zero(innerEncoded)
    }
  }

  private fun openPassphraseEnvelopeForMode(
    header: VaultHeader,
    passphrase: CharArray,
  ): VaultOperationResult<ByteArray> {
    if (!isSupportedMode(header.securityMode)) {
      return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    }
    if (header.securityMode == SecurityMode.STANDARD) {
      return when (val res = engine.openVmkWithPassphrase(header.passphraseEnvelope, passphrase)) {
        is CryptoResult.Success -> VaultOperationResult.Success(res.value)
        is CryptoResult.Failure -> VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
      }
    }
    val outerAd = AndroidFortressKeyProvider.buildFortressOuterAd(
      formatVersion = header.formatVersion,
      vaultId = header.vaultId,
      securityMode = SecurityMode.HARDWARE_BOUND,
      argon2Parameters = header.argon2Parameters,
    )
    val innerEncoded = when (
      val decRes = fortressKeyProvider.decryptOuter(
        vaultId = header.vaultId,
        outerCiphertext = header.passphraseEnvelope.ciphertext,
        associatedData = outerAd,
      )
    ) {
      is FortressCryptoResult.Success -> decRes.value
      is FortressCryptoResult.TemporaryFailure -> {
        return VaultOperationResult.Failure(VaultError.HARDWARE_KEY_TEMPORARY_ERROR)
      }
      is FortressCryptoResult.HardwareUnavailable,
      FortressCryptoResult.KeyMissing,
      FortressCryptoResult.KeyInvalidated,
      -> return VaultOperationResult.Failure(VaultError.HARDWARE_KEY_UNAVAILABLE)
      FortressCryptoResult.AuthenticationFailed -> {
        return VaultOperationResult.Failure(VaultError.HARDWARE_KEY_MISMATCH)
      }
    }
    return try {
      val innerEnvelope = when (val parsed = PassphraseEnvelope.decode(innerEncoded)) {
        is CryptoResult.Success -> parsed.value
        is CryptoResult.Failure -> return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
      }
      try {
        val paramsMatch =
          innerEnvelope.formatVersion == header.formatVersion &&
            innerEnvelope.securityMode == SecurityMode.HARDWARE_BOUND &&
            innerEnvelope.vaultId.contentEquals(header.vaultId) &&
            innerEnvelope.argon2Parameters.memoryKiB == header.argon2Parameters.memoryKiB &&
            innerEnvelope.argon2Parameters.iterations == header.argon2Parameters.iterations &&
            innerEnvelope.argon2Parameters.parallelism == header.argon2Parameters.parallelism &&
            innerEnvelope.argon2Parameters.salt.contentEquals(header.argon2Parameters.salt)
        if (!paramsMatch) {
          return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
        }
        when (val openRes = engine.openVmkWithPassphrase(innerEnvelope, passphrase)) {
          is CryptoResult.Success -> VaultOperationResult.Success(openRes.value)
          is CryptoResult.Failure -> VaultOperationResult.Failure(VaultError.UNLOCK_FAILED)
        }
      } finally {
        innerEnvelope.argon2Parameters.wipeSalt()
      }
    } finally {
      MemoryWipe.zero(innerEncoded)
    }
  }

  internal fun verifySessionMatchesRepository(session: VaultSession): VaultError? {
    if (!session.isActive) return VaultError.UNLOCK_FAILED
    val sessionVaultId = try {
      session.copyVaultId()
    } catch (_: IllegalStateException) {
      return VaultError.UNLOCK_FAILED
    }
    val header = when (val res = readAndParseHeader()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> {
        MemoryWipe.zero(sessionVaultId)
        return res.error
      }
    }
    return try {
      if (!MessageDigest.isEqual(sessionVaultId, header.vaultId) ||
        session.securityMode != header.securityMode
      ) {
        VaultError.SESSION_VAULT_MISMATCH
      } else {
        null
      }
    } finally {
      header.argon2Parameters.wipeSalt()
      MemoryWipe.zero(sessionVaultId)
    }
  }

  /** Reads the header, or its second copy when the main file is missing or unreadable. */
  private fun readAndParseHeader(): VaultOperationResult<VaultHeader> {
    if (!vaultExists()) {
      return VaultOperationResult.Failure(VaultError.VAULT_NOT_FOUND)
    }
    val main = readHeaderFile(headerFile)
    if (main is VaultOperationResult.Success) return main
    val copy = readHeaderFile(headerCopyFile)
    return if (copy is VaultOperationResult.Success) copy else main
  }

  private fun readHeaderFile(file: File): VaultOperationResult<VaultHeader> {
    val bytes = try {
      AtomicFileWriter.readBounded(file, VaultConstants.MAX_HEADER_FILE_BYTES)
    } catch (_: IOException) {
      null
    } ?: return VaultOperationResult.Failure(VaultError.CORRUPTED_OR_INVALID_VAULT)
    return when (val parsed = VaultHeader.decode(bytes)) {
      is CryptoResult.Success -> VaultOperationResult.Success(parsed.value)
      is CryptoResult.Failure -> VaultOperationResult.Failure(parsed.reason.toVaultFileError())
    }
  }

  private fun CryptoErrorReason.toVaultFileError(): VaultError =
    if (this == CryptoErrorReason.NEWER_VERSION) VaultError.NEWER_VERSION else VaultError.CORRUPTED_OR_INVALID_VAULT

  private fun samePassphrasePart(a: VaultHeader, b: VaultHeader): Boolean =
    a.passphraseEnvelope.encode().contentEquals(b.passphraseEnvelope.encode()) &&
      a.argon2Parameters.salt.contentEquals(b.argon2Parameters.salt) &&
      a.argon2Parameters.memoryKiB == b.argon2Parameters.memoryKiB &&
      a.argon2Parameters.iterations == b.argon2Parameters.iterations &&
      a.argon2Parameters.parallelism == b.argon2Parameters.parallelism

  private fun sameRecoveryPart(a: VaultHeader, b: VaultHeader): Boolean =
    a.recoveryEnvelope.encode().contentEquals(b.recoveryEnvelope.encode())

  private fun readDifferentHeaderCopy(main: VaultHeader, same: (VaultHeader) -> Boolean): VaultHeader? {
    val copy = (readHeaderFile(headerCopyFile) as? VaultOperationResult.Success)?.value ?: return null
    if (copy.vaultId.contentEquals(main.vaultId) && copy.securityMode == main.securityMode && !same(copy)) return copy
    copy.argon2Parameters.wipeSalt()
    return null
  }

  private fun VaultHeader.combinedWith(passphraseFrom: VaultHeader, recoveryFrom: VaultHeader) = VaultHeader(
    formatVersion = formatVersion,
    vaultId = vaultId,
    securityMode = securityMode,
    argon2Parameters = passphraseFrom.argon2Parameters,
    passphraseEnvelope = passphraseFrom.passphraseEnvelope,
    recoveryEnvelope = recoveryFrom.recoveryEnvelope,
  )

  /**
   * Saves a changed header. The copy is removed first, so an old passphrase or recovery code can never
   * stay usable through it. The part that did not change is kept separately in each file, because if
   * the two differ, only one of them is good and it is not known which.
   */
  private fun writeHeaderFiles(updated: VaultHeader, newPassphrase: Boolean) {
    val oldCopy = (readHeaderFile(headerCopyFile) as? VaultOperationResult.Success)?.value
      ?.takeIf { it.vaultId.contentEquals(updated.vaultId) && it.securityMode == updated.securityMode }
    val copyBytes = when {
      oldCopy == null -> updated.encode()
      newPassphrase -> updated.combinedWith(passphraseFrom = updated, recoveryFrom = oldCopy).encode()
      else -> updated.combinedWith(passphraseFrom = oldCopy, recoveryFrom = updated).encode()
    }
    if (headerFile.isFile && headerCopyFile.exists() && !headerCopyFile.delete()) {
      throw IOException("Could not replace the header copy.")
    }
    AtomicFileWriter.writeAtomically(headerFile, updated.encode())
    try {
      AtomicFileWriter.writeAtomically(headerCopyFile, copyBytes)
    } catch (_: IOException) {
      headerCopyFile.delete()
    }
  }

  /**
   * Recreates a missing or unreadable header file from the other one. A part that has just opened the
   * vault is proven good, so it also replaces a differing part. Never fails the caller.
   */
  private fun healHeaderFiles(provenPassphrase: VaultHeader? = null, provenRecovery: VaultHeader? = null) {
    synchronized(headerLock) {
      try {
        val main = (readHeaderFile(headerFile) as? VaultOperationResult.Success)?.value
        val copy = (readHeaderFile(headerCopyFile) as? VaultOperationResult.Success)?.value
        val any = main ?: copy ?: return
        val proven = provenPassphrase ?: provenRecovery
        if (proven != null && !proven.vaultId.contentEquals(any.vaultId)) return
        // Something else saved a newer header in the meantime. Leave it alone.
        val known = listOfNotNull(main, copy)
        if (provenPassphrase != null && known.none { samePassphrasePart(it, provenPassphrase) }) return
        if (provenRecovery != null && known.none { sameRecoveryPart(it, provenRecovery) }) return
        for ((file, current) in listOf(headerFile to main, headerCopyFile to copy)) {
          val base = current ?: any
          val wanted = base.combinedWith(provenPassphrase ?: base, provenRecovery ?: base)
          if (current == null || !samePassphrasePart(current, wanted) || !sameRecoveryPart(current, wanted)) {
            AtomicFileWriter.writeAtomically(file, wanted.encode())
          }
        }
      } catch (_: IOException) {
        // The vault still opens from the good file. Repaired at the next unlock.
      }
    }
  }

  /** True when the stored recovery part is damaged in one of the two header files. */
  internal fun isRecoveryPartInDoubt(): Boolean = synchronized(headerLock) {
    val main = (readHeaderFile(headerFile) as? VaultOperationResult.Success)?.value ?: return false
    readDifferentHeaderCopy(main) { sameRecoveryPart(it, main) } != null
  }

  /** Decrypts one item completely in memory to prove that it is readable. Null means it is good. */
  internal fun checkItem(session: VaultSession, item: VaultItemMetadata): VaultError? =
    when (val res = readDecryptedItemBytes(session, item)) {
      is VaultOperationResult.Success -> {
        val sizeMatches = res.value.size.toLong() == item.plaintextSizeBytes
        MemoryWipe.zero(res.value)
        if (sizeMatches) null else VaultError.DAMAGED_ITEM
      }
      is VaultOperationResult.Failure -> res.error
    }

  /** Reads and decrypts everything in the vault. Changes nothing. */
  fun checkHealth(
    session: VaultSession,
    isCancelled: () -> Boolean = { false },
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
  ): VaultOperationResult<VaultHealthReport> {
    val items = when (val index = loadIndex(session)) {
      is VaultOperationResult.Success -> index.value.items
      is VaultOperationResult.Failure -> return index
    }
    val damaged = ArrayList<String>()
    for ((i, item) in items.withIndex()) {
      if (isCancelled()) return VaultOperationResult.Failure(VaultError.IMPORT_CANCELLED)
      when (val error = checkItem(session, item)) {
        null -> Unit
        // The item may have been edited or deleted since the list was read.
        VaultError.DAMAGED_ITEM -> {
          val latest = (loadIndex(session) as? VaultOperationResult.Success)?.value?.items ?: items
          if (latest.any { it.objectId.contentEquals(item.objectId) }) damaged.add(item.name)
        }
        else -> return VaultOperationResult.Failure(error)
      }
      onProgress(i + 1, items.size)
    }
    return VaultOperationResult.Success(VaultHealthReport(items.size, damaged, isRecoveryPartInDoubt()))
  }
}

class VaultHealthReport(
  val itemCount: Int,
  val damagedNames: List<String>,
  val recoveryPartInDoubt: Boolean,
)
