package com.aegisvault.app.vault

import com.aegisvault.app.crypto.AdPurpose
import com.aegisvault.app.crypto.AssociatedDataBuilder
import com.aegisvault.app.crypto.AssociatedDataContext
import com.aegisvault.app.crypto.AndroidFortressKeyProvider
import com.aegisvault.app.crypto.BiometricKeyDeleter
import com.aegisvault.app.crypto.BiometricKeyManager
import com.aegisvault.app.crypto.CryptoConstants
import com.aegisvault.app.crypto.CryptoEngine
import com.aegisvault.app.crypto.CryptoErrorReason
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.DefaultCryptoEngine
import com.aegisvault.app.crypto.FortressCryptoResult
import com.aegisvault.app.crypto.FortressKeyProvider
import com.aegisvault.app.crypto.FortressKeyVerification
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.PassphraseEnvelope
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.crypto.Sha256Hasher
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class BackupError {
  VAULT_LOCKED,
  SESSION_VAULT_MISMATCH,
  VAULT_ALREADY_EXISTS,
  VAULT_ID_ALREADY_INSTALLED,
  VAULT_TYPE_ALREADY_EXISTS,
  CONVERSION_BLOCKED_STANDARD_EXISTS,
  WRONG_RECOVERY_CODE,
  INVALID_PASSPHRASE,
  COMMON_PASSPHRASE,
  CORRUPTED_OR_INVALID_BACKUP,
  DAMAGED_SOURCE_ITEM,
  CANCELLED,
  LOW_STORAGE,
  IO_ERROR,
  VERIFICATION_FAILED,
  FORTRESS_HARDWARE_UNAVAILABLE,
  FORTRESS_HARDWARE_TEMPORARY_ERROR,
  NEWER_VERSION,
  RECOVERY_PART_DAMAGED,
}

sealed class BackupResult<out T> {
  data class Success<T>(val value: T) : BackupResult<T>()
  /** [damagedNames] lists unreadable items when the other [healthyCount] items can still be saved. */
  data class Failure(
    val error: BackupError,
    val damagedNames: List<String> = emptyList(),
    val healthyCount: Int = 0,
  ) : BackupResult<Nothing>()
}

data class BackupPreview(
  val createdAtEpochMs: Long,
  val itemCount: Int,
  val indexRevision: Long,
  val belongsToOtherVault: Boolean = false,
  val securityMode: SecurityMode = SecurityMode.STANDARD,
  val skippedNames: List<String> = emptyList(),
)

data class BackupProgress(
  val completedObjects: Int,
  val totalObjects: Int,
  val isVerifying: Boolean,
)

/**
 * Handles creation, post-write verification, inspection, zero-write test-restore,
 * and staged atomic restore for portable `.aegisbackup` archives.
 *
 * Security invariants:
 * - Never includes the passphrase envelope in a backup file.
 * - Decrypts every object in memory before writing a backup, so silent damage is found then.
 * - Treats every backup input stream as hostile: strict lengths, duplicate ID rejection,
 *   no names from the file used as filesystem paths, SHA-256 verification, verified-end
 *   decryption on test-restore & restore, and zero trailing bytes.
 * - Restores into a sibling staging folder and renames atomically into place only as the final
 *   step. Never overwrites an existing vault.
 */
class VaultBackupManager(
  private val engine: CryptoEngine = DefaultCryptoEngine(),
  private val biometricKeyDeleter: BiometricKeyDeleter = BiometricKeyManager,
  private val fortressKeyProvider: FortressKeyProvider = AndroidFortressKeyProvider,
) {
  suspend fun createAndVerifyBackupAsync(
    repository: VaultRepository,
    session: VaultSession,
    outputStreamProvider: () -> OutputStream?,
    verifyInputStreamProvider: () -> InputStream?,
    isCancelled: () -> Boolean = { false },
    onProgress: (BackupProgress) -> Unit = {},
    nowEpochMs: Long = System.currentTimeMillis(),
    skipDamagedItems: Boolean = false,
  ): BackupResult<BackupPreview> = withContext(Dispatchers.IO) {
    runBackupIoSafely {
      createAndVerifyBackup(
        repository = repository,
        session = session,
        outputStreamProvider = outputStreamProvider,
        verifyInputStreamProvider = verifyInputStreamProvider,
        isCancelled = isCancelled,
        onProgress = onProgress,
        nowEpochMs = nowEpochMs,
        skipDamagedItems = skipDamagedItems,
      )
    }
  }

  fun createAndVerifyBackup(
    repository: VaultRepository,
    session: VaultSession,
    outputStreamProvider: () -> OutputStream?,
    verifyInputStreamProvider: () -> InputStream?,
    isCancelled: () -> Boolean = { false },
    onProgress: (BackupProgress) -> Unit = {},
    nowEpochMs: Long = System.currentTimeMillis(),
    skipDamagedItems: Boolean = false,
  ): BackupResult<BackupPreview> {
    if (!session.isActive) return BackupResult.Failure(BackupError.VAULT_LOCKED)
    if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)
    repository.verifySessionMatchesRepository(session)?.let { err ->
      return if (err == VaultError.SESSION_VAULT_MISMATCH) {
        BackupResult.Failure(BackupError.SESSION_VAULT_MISMATCH)
      } else {
        BackupResult.Failure(BackupError.VAULT_LOCKED)
      }
    }

    val vaultHeader = when (val res = repository.readHeaderForInspection()) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return BackupResult.Failure(BackupError.IO_ERROR)
    }
    val index = when (val res = repository.loadIndex(session)) {
      is VaultOperationResult.Success -> res.value
      is VaultOperationResult.Failure -> return BackupResult.Failure(BackupError.IO_ERROR)
    }
    val objectsDir = repository.objectsDirForTest()
    if (repository.isRecoveryPartInDoubt()) {
      vaultHeader.argon2Parameters.wipeSalt()
      return BackupResult.Failure(BackupError.RECOVERY_PART_DAMAGED)
    }

    return try {
      // Phase 1: Prove that every object still decrypts, then hash its ciphertext.
      val skipped = ArrayList<String>()
      val manifestItems = ArrayList<BackupManifestItem>(index.items.size)
      val sourceFiles = ArrayList<File>(index.items.size)
      for ((i, item) in index.items.withIndex()) {
        if (!session.isActive) return BackupResult.Failure(BackupError.VAULT_LOCKED)
        if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)

        val objectFile = File(objectsDir, item.objectFileName())
        if (!objectFile.exists() || !objectFile.isFile ||
          objectFile.length() != item.ciphertextLengthBytes ||
          item.ciphertextLengthBytes > VaultConstants.MAX_BACKUP_OBJECT_BYTES
        ) {
          skipped.add(item.name)
          continue
        }
        when (repository.checkItem(session, item)) {
          null -> Unit
          VaultError.DAMAGED_ITEM -> {
            skipped.add(item.name)
            continue
          }
          else -> return BackupResult.Failure(BackupError.VAULT_LOCKED)
        }
        val sha256 = hashFileSha256(objectFile, item.ciphertextLengthBytes, session, isCancelled)
        if (sha256 == null) {
          if (!session.isActive) return BackupResult.Failure(BackupError.VAULT_LOCKED)
          if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)
          skipped.add(item.name)
          continue
        }

        manifestItems.add(BackupManifestItem(metadata = item, ciphertextSha256 = sha256))
        sourceFiles.add(objectFile)
        onProgress(BackupProgress(completedObjects = i, totalObjects = index.items.size, isVerifying = false))
      }

      if (skipped.isNotEmpty() && (!skipDamagedItems || manifestItems.isEmpty())) {
        // Nothing has been written yet. The user decides whether to back up the rest.
        return BackupResult.Failure(BackupError.DAMAGED_SOURCE_ITEM, skipped, manifestItems.size)
      }

      val backupHeader = BackupHeader(
        formatVersion = VaultConstants.FORMAT_VERSION,
        vaultId = vaultHeader.vaultId,
        securityMode = vaultHeader.securityMode,
        recoveryEnvelope = vaultHeader.recoveryEnvelope,
      )
      val headerBytes = backupHeader.encode()

      val manifest = BackupManifest(
        createdAtEpochMs = nowEpochMs,
        indexRevision = index.revision,
        items = manifestItems,
        folders = index.folders,
      )
      val manifestPlaintext = manifest.encode()
      val manifestAd = buildManifestAd(vaultHeader.formatVersion, vaultHeader.vaultId, vaultHeader.securityMode)
      val manifestCiphertext = try {
        session.useBackupManifestKey { key ->
          engine.encryptSmall(key, manifestPlaintext, manifestAd)
        }
      } finally {
        MemoryWipe.zero(manifestPlaintext)
      }

      // Phase 2: Stream header, encrypted manifest, and raw object ciphertexts verbatim.
      val outStream = outputStreamProvider() ?: return BackupResult.Failure(BackupError.IO_ERROR)
      outStream.use { out ->
        val dataOut = DataOutputStream(out)
        dataOut.write(headerBytes)
        dataOut.writeInt(manifestCiphertext.size)
        dataOut.write(manifestCiphertext)

        val copyBuf = ByteArray(STREAM_BUFFER_SIZE)
        val hasher = Sha256Hasher()
        for (i in manifestItems.indices) {
          if (!session.isActive) return BackupResult.Failure(BackupError.VAULT_LOCKED)
          if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)

          val entry = manifestItems[i]
          val file = sourceFiles[i]
          hasher.reset()
          var copied = 0L
          FileInputStream(file).use { fis ->
            while (true) {
              if (!session.isActive) return BackupResult.Failure(BackupError.VAULT_LOCKED)
              if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)
              val n = fis.read(copyBuf)
              if (n == -1) break
              copied += n
              if (copied > entry.metadata.ciphertextLengthBytes) {
                return BackupResult.Failure(BackupError.DAMAGED_SOURCE_ITEM)
              }
              hasher.update(copyBuf, 0, n)
              dataOut.write(copyBuf, 0, n)
            }
          }
          if (copied != entry.metadata.ciphertextLengthBytes ||
            !MessageDigest.isEqual(hasher.finish(), entry.ciphertextSha256)
          ) {
            return BackupResult.Failure(BackupError.DAMAGED_SOURCE_ITEM)
          }
          onProgress(BackupProgress(completedObjects = i + 1, totalObjects = manifestItems.size, isVerifying = false))
        }
        dataOut.flush()
      }

      // Phase 3: Reopen the written backup file and verify it completely before reporting success.
      val verifyStream = verifyInputStreamProvider()
        ?: return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
      val verifyRes = verifyStream.use { input ->
        verifyWrittenBackupWithSession(
          input = input,
          session = session,
          expectedVaultId = vaultHeader.vaultId,
          expectedHeaderBytes = headerBytes,
          expectedManifestCiphertext = manifestCiphertext,
          isCancelled = isCancelled,
          onProgress = onProgress,
        )
      }
      return when (verifyRes) {
        is BackupResult.Success -> {
          // An incomplete backup must not silence the reminder, so only a complete one is recorded.
          if (skipped.isEmpty()) {
            BackupRecordStore(engine).save(session, repository.vaultDirForBackup(), index.items, nowEpochMs)
          }
          BackupResult.Success(BackupPreview(
            createdAtEpochMs = nowEpochMs,
            itemCount = manifestItems.size,
            indexRevision = index.revision,
            securityMode = vaultHeader.securityMode,
            skippedNames = skipped,
          ))
        }
        is BackupResult.Failure -> verifyRes
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: IOException) {
      BackupResult.Failure(BackupError.IO_ERROR)
    } catch (_: SecurityException) {
      BackupResult.Failure(BackupError.IO_ERROR)
    } catch (_: IllegalStateException) {
      BackupResult.Failure(BackupError.VAULT_LOCKED)
    } catch (_: IllegalArgumentException) {
      BackupResult.Failure(BackupError.CORRUPTED_OR_INVALID_BACKUP)
    } catch (_: OutOfMemoryError) {
      BackupResult.Failure(BackupError.IO_ERROR)
    } finally {
      vaultHeader.argon2Parameters.wipeSalt()
    }
  }

  private fun verifyWrittenBackupWithSession(
    input: InputStream,
    session: VaultSession,
    expectedVaultId: ByteArray,
    expectedHeaderBytes: ByteArray,
    expectedManifestCiphertext: ByteArray,
    isCancelled: () -> Boolean,
    onProgress: (BackupProgress) -> Unit,
  ): BackupResult<BackupPreview> {
    if (!session.isActive) return BackupResult.Failure(BackupError.VAULT_LOCKED)
    if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)

    // Compare the exact header bytes (including recovery envelope) with what was written.
    val actualHeaderBytes = readExactBytes(input, expectedHeaderBytes.size)
      ?: return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
    if (!MessageDigest.isEqual(actualHeaderBytes, expectedHeaderBytes)) {
      return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
    }

    val header = when (val res = BackupHeader.readFrom(actualHeaderBytes.inputStream())) {
      is CryptoResult.Success -> res.value
      is CryptoResult.Failure -> return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
    }
    if (!header.vaultId.contentEquals(expectedVaultId)) {
      return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
    }

    val manifestCiphertext = readBoundedLengthPrefixedBytes(input, VaultConstants.MAX_BACKUP_MANIFEST_BYTES)
      ?: return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
    // Compare the exact encrypted manifest bytes with what was written.
    if (!MessageDigest.isEqual(manifestCiphertext, expectedManifestCiphertext)) {
      return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
    }
    val manifestAd = buildManifestAd(header.formatVersion, header.vaultId, header.securityMode)
    val manifestPlaintext = when (
      val dec = session.useBackupManifestKey { key ->
        engine.decryptSmall(key, manifestCiphertext, manifestAd)
      }
    ) {
      is CryptoResult.Success -> dec.value
      is CryptoResult.Failure -> return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
    }

    val manifest = try {
      when (val parsed = BackupManifest.decode(manifestPlaintext, engine::expectedStreamCiphertextLength)) {
        is CryptoResult.Success -> parsed.value
        is CryptoResult.Failure -> return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
      }
    } finally {
      MemoryWipe.zero(manifestPlaintext)
    }

    val buf = ByteArray(STREAM_BUFFER_SIZE)
    val hasher = Sha256Hasher()
    for ((i, entry) in manifest.items.withIndex()) {
      if (!session.isActive) return BackupResult.Failure(BackupError.VAULT_LOCKED)
      if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)

      val expectedLen = entry.metadata.ciphertextLengthBytes
      hasher.reset()
      var readTotal = 0L
      while (readTotal < expectedLen) {
        if (!session.isActive) return BackupResult.Failure(BackupError.VAULT_LOCKED)
        if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)
        val toRead = minOf(buf.size.toLong(), expectedLen - readTotal).toInt()
        val n = input.read(buf, 0, toRead)
        if (n == -1) return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
        hasher.update(buf, 0, n)
        readTotal += n
      }
      if (!MessageDigest.isEqual(hasher.finish(), entry.ciphertextSha256)) {
        return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
      }
      onProgress(BackupProgress(completedObjects = i + 1, totalObjects = manifest.items.size, isVerifying = true))
    }

    // Fail closed if any trailing byte exists after the final object.
    if (input.read() != -1) {
      return BackupResult.Failure(BackupError.VERIFICATION_FAILED)
    }

    return BackupResult.Success(
      BackupPreview(
        createdAtEpochMs = manifest.createdAtEpochMs,
        itemCount = manifest.items.size,
        indexRevision = manifest.indexRevision,
      ),
    )
  }

  suspend fun inspectBackupAsync(
    inputStreamProvider: () -> InputStream?,
    recoveryCodeInput: CharArray,
    registry: VaultRegistry? = null,
  ): BackupResult<BackupPreview> = withContext(Dispatchers.IO) {
    runBackupIoSafely {
      val stream = inputStreamProvider() ?: return@runBackupIoSafely BackupResult.Failure(BackupError.IO_ERROR)
      stream.use { input ->
        inspectBackup(input, recoveryCodeInput, registry)
      }
    }
  }

  /**
   * Opens the recovery envelope and decrypts the manifest to show backup creation date and item
   * count without writing anything to disk.
   */
  fun inspectBackup(
    input: InputStream,
    recoveryCodeInput: CharArray,
    registry: VaultRegistry? = null,
  ): BackupResult<BackupPreview> {
    val parsed = openHeaderAndManifestWithRecovery(input, recoveryCodeInput)
    return when (parsed) {
      is BackupResult.Success -> {
        val opened = parsed.value
        try {
          if (registry != null) {
            val checkErr = synchronized(registry.registryLock) {
              checkBackupCompatibilityLocked(
                registry = registry,
                vaultId = opened.header.vaultId,
                backupMode = opened.header.securityMode,
                allowFortressDowngradeToStandard = false,
                checkFreeSlot = true,
              )
            }
            if (checkErr != null) {
              return BackupResult.Failure(checkErr)
            }
          }
          BackupResult.Success(
            BackupPreview(
              createdAtEpochMs = opened.manifest.createdAtEpochMs,
              itemCount = opened.manifest.items.size,
              indexRevision = opened.manifest.indexRevision,
              securityMode = opened.header.securityMode,
            ),
          )
        } finally {
          opened.close()
        }
      }
      is BackupResult.Failure -> parsed
    }
  }

  suspend fun verifyBackupForTestRestoreAsync(
    inputStreamProvider: () -> InputStream?,
    recoveryCodeInput: CharArray,
    expectedVaultId: ByteArray? = null,
    isCancelled: () -> Boolean = { false },
    onProgress: (BackupProgress) -> Unit = {},
  ): BackupResult<BackupPreview> = withContext(Dispatchers.IO) {
    runBackupIoSafely {
      val stream = inputStreamProvider() ?: return@runBackupIoSafely BackupResult.Failure(BackupError.IO_ERROR)
      stream.use { input ->
        verifyBackupForTestRestore(input, recoveryCodeInput, expectedVaultId, isCancelled, onProgress)
      }
    }
  }

  /**
   * Performs complete verification of a backup file using the recovery code: checks strict header,
   * decrypts manifest, checks every object's exact length and SHA-256 hash, decrypts every object
   * to its verified end (wiping plaintext immediately), and rejects trailing bytes. Writes nothing.
   */
  fun verifyBackupForTestRestore(
    input: InputStream,
    recoveryCodeInput: CharArray,
    expectedVaultId: ByteArray? = null,
    isCancelled: () -> Boolean = { false },
    onProgress: (BackupProgress) -> Unit = {},
  ): BackupResult<BackupPreview> {
    val opened = when (val res = openHeaderAndManifestWithRecovery(input, recoveryCodeInput)) {
      is BackupResult.Success -> res.value
      is BackupResult.Failure -> return res
    }
    return try {
      val manifest = opened.manifest
      val damaged = ArrayList<String>()
      var truncated = false
      for ((i, entry) in manifest.items.withIndex()) {
        if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)

        val item = entry.metadata
        val ciphertext = if (truncated) {
          null
        } else {
          readExactObjectBytes(input, item.ciphertextLengthBytes, isCancelled)
        }
        if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)
        // The length comes from the authenticated list, so a damaged item never shifts the next one.
        if (ciphertext == null) truncated = true
        if (ciphertext == null || !MessageDigest.isEqual(Sha256Hasher.hash(ciphertext), entry.ciphertextSha256)) {
          damaged.add(item.name)
          onProgress(BackupProgress(completedObjects = i + 1, totalObjects = manifest.items.size, isVerifying = true))
          continue
        }

        if (!verifyObjectDecryptsToEnd(opened, item, ciphertext)) {
          damaged.add(item.name)
        }
        onProgress(BackupProgress(completedObjects = i + 1, totalObjects = manifest.items.size, isVerifying = true))
      }

      if (input.read() != -1) {
        return BackupResult.Failure(BackupError.CORRUPTED_OR_INVALID_BACKUP)
      }

      if (damaged.isNotEmpty()) {
        return BackupResult.Failure(
          BackupError.CORRUPTED_OR_INVALID_BACKUP,
          damaged,
          manifest.items.size - damaged.size,
        )
      }

      val belongsToOtherVault = expectedVaultId != null &&
        !MessageDigest.isEqual(opened.header.vaultId, expectedVaultId)

      BackupResult.Success(
        BackupPreview(
          createdAtEpochMs = manifest.createdAtEpochMs,
          itemCount = manifest.items.size,
          indexRevision = manifest.indexRevision,
          belongsToOtherVault = belongsToOtherVault,
          securityMode = opened.header.securityMode,
        ),
      )
    } catch (_: IOException) {
      BackupResult.Failure(BackupError.CORRUPTED_OR_INVALID_BACKUP)
    } finally {
      opened.close()
    }
  }

  suspend fun restoreBackupAsync(
    inputStreamProvider: () -> InputStream?,
    recoveryCodeInput: CharArray,
    newPassphrase: CharArray,
    targetVaultDir: File,
    allowFortressDowngradeToStandard: Boolean = false,
    registry: VaultRegistry? = null,
    isCancelled: () -> Boolean = { false },
    onProgress: (BackupProgress) -> Unit = {},
    skipDamagedItems: Boolean = false,
  ): BackupResult<BackupPreview> = withContext(Dispatchers.IO) {
    runBackupIoSafely {
      val stream = inputStreamProvider() ?: return@runBackupIoSafely BackupResult.Failure(BackupError.IO_ERROR)
      stream.use { input ->
        restoreBackup(
          input = input,
          recoveryCodeInput = recoveryCodeInput,
          newPassphrase = newPassphrase,
          targetVaultDir = targetVaultDir,
          allowFortressDowngradeToStandard = allowFortressDowngradeToStandard,
          registry = registry,
          isCancelled = isCancelled,
          onProgress = onProgress,
          skipDamagedItems = skipDamagedItems,
        )
      }
    }
  }

  /**
   * Restores a backup into a staging directory, verifying every SHA-256 hash and decrypting every
   * object to its verified end before atomically renaming the staging directory into [targetVaultDir].
   * Never overwrites an existing vault. On any failure, deletes the staging directory.
   *
   * For Fortress (`HARDWARE_BOUND`) backups:
   * - Attempts to create a new hardware-backed Keystore key on this device.
   * - If hardware backing is unavailable and [allowFortressDowngradeToStandard] is false, fails
   *   with [BackupError.FORTRESS_HARDWARE_UNAVAILABLE] without creating any vault.
   * - If [allowFortressDowngradeToStandard] is true, re-encrypts every object in memory with a fresh
   *   DEK under `STANDARD`, re-seals the recovery envelope and passphrase envelope under `STANDARD`,
   *   and encrypts the index under `STANDARD` (never writing plaintext to disk).
   */
  fun restoreBackup(
    input: InputStream,
    recoveryCodeInput: CharArray,
    newPassphrase: CharArray,
    targetVaultDir: File,
    allowFortressDowngradeToStandard: Boolean = false,
    registry: VaultRegistry? = null,
    isCancelled: () -> Boolean = { false },
    onProgress: (BackupProgress) -> Unit = {},
    skipDamagedItems: Boolean = false,
  ): BackupResult<BackupPreview> {
    if (hasExistingVaultData(targetVaultDir)) {
      return BackupResult.Failure(BackupError.VAULT_ALREADY_EXISTS)
    }
    when (PassphraseValidator.validate(CharBuffer.wrap(newPassphrase))) {
      PassphraseValidationResult.TooShort -> return BackupResult.Failure(BackupError.INVALID_PASSPHRASE)
      PassphraseValidationResult.CommonPassword -> return BackupResult.Failure(BackupError.COMMON_PASSPHRASE)
      is PassphraseValidationResult.Valid -> Unit
    }

    val parentDir = targetVaultDir.parentFile ?: return BackupResult.Failure(BackupError.IO_ERROR)
    if (!parentDir.exists() && !parentDir.mkdirs()) {
      return BackupResult.Failure(BackupError.IO_ERROR)
    }
    cleanupAbandonedStagingDirs(parentDir)

    val opened = when (val res = openHeaderAndManifestWithRecovery(input, recoveryCodeInput)) {
      is BackupResult.Success -> res.value
      is BackupResult.Failure -> return res
    }

    val stagingSuffix = toHexLower(engine.generateRandomBytes(8))
    val stagingDir = File(parentDir, "${VaultConstants.BACKUP_STAGING_PREFIX}$stagingSuffix")
    val stagingObjectsDir = File(stagingDir, VaultConstants.OBJECTS_DIR_NAME)
    var committed = false
    var createdFortressKey = false
    var newParams: com.aegisvault.app.crypto.Argon2Parameters? = null
    var recoverySecretForReseal: ByteArray? = null

    return try {
      // Compare the backup's vault ID and type against EVERY installed vault BEFORE any Keystore op.
      if (registry != null) {
        val preCheckError = synchronized(registry.registryLock) {
          when {
            hasExistingVaultData(targetVaultDir) -> BackupError.VAULT_ALREADY_EXISTS
            else -> checkBackupCompatibilityLocked(
              registry = registry,
              vaultId = opened.header.vaultId,
              backupMode = opened.header.securityMode,
              allowFortressDowngradeToStandard = allowFortressDowngradeToStandard,
              checkFreeSlot = false,
            )
          }
        }
        if (preCheckError != null) {
          return BackupResult.Failure(preCheckError)
        }
      }

      val targetMode: SecurityMode
      val isDowngrading: Boolean
      if (opened.header.securityMode == SecurityMode.HARDWARE_BOUND) {
        if (allowFortressDowngradeToStandard) {
          targetMode = SecurityMode.STANDARD
          isDowngrading = true
        } else {
          when (val keyRes = FortressKeyVerification.generateAndVerify(fortressKeyProvider, opened.header.vaultId, engine)) {
            is FortressCryptoResult.Success -> {
              if (keyRes.value == HardwareSecurityLevel.NONE) {
                fortressKeyProvider.deleteKey(opened.header.vaultId)
                return BackupResult.Failure(BackupError.FORTRESS_HARDWARE_UNAVAILABLE)
              }
              createdFortressKey = true
              targetMode = SecurityMode.HARDWARE_BOUND
              isDowngrading = false
            }
            is FortressCryptoResult.TemporaryFailure -> {
              return BackupResult.Failure(BackupError.FORTRESS_HARDWARE_TEMPORARY_ERROR)
            }
            is FortressCryptoResult.HardwareUnavailable,
            FortressCryptoResult.KeyMissing,
            FortressCryptoResult.KeyInvalidated,
            FortressCryptoResult.AuthenticationFailed,
            -> {
              return BackupResult.Failure(BackupError.FORTRESS_HARDWARE_UNAVAILABLE)
            }
          }
        }
      } else {
        targetMode = SecurityMode.STANDARD
        isDowngrading = false
      }

      if (!stagingObjectsDir.mkdirs()) {
        return BackupResult.Failure(BackupError.IO_ERROR)
      }

      val manifest = opened.manifest
      val restoredItems = ArrayList<VaultItemMetadata>(manifest.items.size)
      val damaged = ArrayList<String>()
      var truncated = false

      for ((i, entry) in manifest.items.withIndex()) {
        if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)

        val item = entry.metadata
        val ciphertext = if (truncated) {
          null
        } else {
          readExactObjectBytes(input, item.ciphertextLengthBytes, isCancelled)
        }
        if (isCancelled()) return BackupResult.Failure(BackupError.CANCELLED)
        // The length comes from the authenticated list, so a damaged item never shifts the next one.
        if (ciphertext == null) truncated = true
        if (ciphertext == null || !MessageDigest.isEqual(Sha256Hasher.hash(ciphertext), entry.ciphertextSha256)) {
          damaged.add(item.name)
          onProgress(BackupProgress(completedObjects = i + 1, totalObjects = manifest.items.size, isVerifying = true))
          continue
        }

        // Path derived strictly from hex-encoded raw 16-byte objectId, never from item.name.
        val outFile = File(stagingObjectsDir, item.objectFileName())
        val restoredItem = if (isDowngrading) {
          reencryptObjectInMemoryForStandard(opened, item, ciphertext, outFile)
        } else {
          // Decrypt completely to verified end in memory (never writing plaintext to disk).
          if (!verifyObjectDecryptsToEnd(opened, item, ciphertext)) {
            null
          } else {
            FileOutputStream(outFile).use { fos ->
              fos.write(ciphertext)
              fos.flush()
              fos.fd.sync()
            }
            item
          }
        }
        if (restoredItem == null) {
          outFile.delete()
          damaged.add(item.name)
        } else {
          restoredItems.add(restoredItem)
        }
        onProgress(BackupProgress(completedObjects = i + 1, totalObjects = manifest.items.size, isVerifying = true))
      }

      if (input.read() != -1) {
        return BackupResult.Failure(BackupError.CORRUPTED_OR_INVALID_BACKUP)
      }

      if (damaged.isNotEmpty() && (!skipDamagedItems || restoredItems.isEmpty())) {
        // The staging folder is removed below. The user decides whether to restore the rest.
        return BackupResult.Failure(BackupError.CORRUPTED_OR_INVALID_BACKUP, damaged, restoredItems.size)
      }

      // Build new VaultHeader with the user's new passphrase envelope + recovery envelope under targetMode.
      val params = engine.generateArgon2Parameters().also { newParams = it }
      val innerPassEnvelope = when (
        val sealRes = engine.sealVmkWithPassphrase(
          vmk = opened.vmk,
          passphrase = newPassphrase,
          vaultId = opened.header.vaultId,
          securityMode = targetMode,
          parameters = params,
        )
      ) {
        is CryptoResult.Success -> sealRes.value
        is CryptoResult.Failure -> return BackupResult.Failure(BackupError.IO_ERROR)
      }

      val finalPassEnvelope = if (targetMode == SecurityMode.HARDWARE_BOUND) {
        val innerEncoded = innerPassEnvelope.encode()
        try {
          val outerAd = AndroidFortressKeyProvider.buildFortressOuterAd(
            formatVersion = CryptoConstants.FORMAT_VERSION,
            vaultId = opened.header.vaultId,
            securityMode = SecurityMode.HARDWARE_BOUND,
            argon2Parameters = params,
          )
          val outerBytes = when (
            val encRes = fortressKeyProvider.encryptOuter(opened.header.vaultId, innerEncoded, outerAd)
          ) {
            is FortressCryptoResult.Success -> encRes.value
            is FortressCryptoResult.TemporaryFailure -> {
              return BackupResult.Failure(BackupError.FORTRESS_HARDWARE_TEMPORARY_ERROR)
            }
            else -> return BackupResult.Failure(BackupError.FORTRESS_HARDWARE_UNAVAILABLE)
          }
          PassphraseEnvelope(
            formatVersion = CryptoConstants.FORMAT_VERSION,
            vaultId = opened.header.vaultId,
            securityMode = SecurityMode.HARDWARE_BOUND,
            argon2Parameters = params,
            ciphertext = outerBytes,
          )
        } finally {
          MemoryWipe.zero(innerEncoded)
        }
      } else {
        innerPassEnvelope
      }

      val finalRecoveryEnvelope = if (isDowngrading) {
        recoverySecretForReseal = when (val dec = engine.decodeAndVerifyRecoveryCode(recoveryCodeInput)) {
          is CryptoResult.Success -> dec.value
          is CryptoResult.Failure -> return BackupResult.Failure(BackupError.WRONG_RECOVERY_CODE)
        }
        when (
          val sealRes = engine.sealVmkWithRecoveryCode(
            vmk = opened.vmk,
            recoverySecret = recoverySecretForReseal,
            vaultId = opened.header.vaultId,
            securityMode = SecurityMode.STANDARD,
          )
        ) {
          is CryptoResult.Success -> sealRes.value
          is CryptoResult.Failure -> return BackupResult.Failure(BackupError.IO_ERROR)
        }
      } else {
        opened.header.recoveryEnvelope
      }

      val restoredHeader = VaultHeader(
        formatVersion = opened.header.formatVersion,
        vaultId = opened.header.vaultId,
        securityMode = targetMode,
        argon2Parameters = finalPassEnvelope.argon2Parameters,
        passphraseEnvelope = finalPassEnvelope,
        recoveryEnvelope = finalRecoveryEnvelope,
      )
      AtomicFileWriter.writeAtomically(
        File(stagingDir, VaultConstants.HEADER_FILE_NAME),
        restoredHeader.encode(),
      )

      val restoredIndex = VaultIndex(
        revision = manifest.indexRevision,
        items = restoredItems,
        folders = manifest.folders,
      )
      val indexPlaintext = restoredIndex.encode()
      val indexCiphertext = try {
        val indexAd = AssociatedDataBuilder.build(
          AssociatedDataContext(
            formatVersion = VaultConstants.FORMAT_VERSION,
            purpose = AdPurpose.INDEX,
            vaultId = opened.header.vaultId,
            securityMode = targetMode,
          ),
        )
        engine.encryptSmall(opened.derivedKeys.indexKey, indexPlaintext, indexAd)
      } finally {
        MemoryWipe.zero(indexPlaintext)
      }
      AtomicFileWriter.writeAtomically(
        File(stagingDir, VaultConstants.INDEX_FILE_NAME),
        indexCiphertext,
      )

      // Final guard under lock: never overwrite an existing vault directory or collide with any
      // installed vault's ID or security mode.
      val finalLock = registry?.registryLock ?: Any()
      val moveError = synchronized(finalLock) {
        if (hasExistingVaultData(targetVaultDir)) {
          return@synchronized BackupError.VAULT_ALREADY_EXISTS
        }
        if (registry != null) {
          if (registry.hasVaultWithIdLocked(opened.header.vaultId)) {
            return@synchronized BackupError.VAULT_ID_ALREADY_INSTALLED
          }
          if (registry.hasVaultWithModeLocked(targetMode)) {
            return@synchronized if (isDowngrading) {
              BackupError.CONVERSION_BLOCKED_STANDARD_EXISTS
            } else {
              BackupError.VAULT_TYPE_ALREADY_EXISTS
            }
          }
        }
        if (targetVaultDir.exists() && !targetVaultDir.delete()) {
          return@synchronized BackupError.VAULT_ALREADY_EXISTS
        }
        try {
          Files.move(
            stagingDir.toPath(),
            targetVaultDir.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
          )
        } catch (_: AtomicMoveNotSupportedException) {
          Files.move(stagingDir.toPath(), targetVaultDir.toPath())
        }
        committed = true
        null
      }
      if (moveError != null) {
        return BackupResult.Failure(moveError)
      }
      val restoredRepo = registry?.repositoryForDir(targetVaultDir)
        ?: VaultRepository(targetVaultDir, engine, biometricKeyDeleter, fortressKeyProvider)
      restoredRepo.deleteBiometricEnrollment(opened.header.vaultId)
      restoredRepo.recordPassphraseTypedNow()

      BackupResult.Success(
        BackupPreview(
          createdAtEpochMs = manifest.createdAtEpochMs,
          itemCount = restoredItems.size,
          indexRevision = manifest.indexRevision,
          securityMode = targetMode,
          skippedNames = damaged,
        ),
      )
    } catch (e: IOException) {
      val msg = e.message?.lowercase().orEmpty()
      if (msg.contains("enospc") || msg.contains("no space")) {
        BackupResult.Failure(BackupError.LOW_STORAGE)
      } else {
        BackupResult.Failure(BackupError.IO_ERROR)
      }
    } finally {
      MemoryWipe.zero(recoverySecretForReseal)
      newParams?.wipeSalt()
      if (!committed && createdFortressKey) {
        fortressKeyProvider.deleteKey(opened.header.vaultId)
      }
      opened.close()
      if (!committed && stagingDir.exists()) {
        stagingDir.deleteRecursively()
      }
    }
  }

  private fun hasExistingVaultData(dir: File): Boolean {
    if (!dir.exists()) return false
    if (!dir.isDirectory) return true
    if (VaultRepository(dir, engine).hasExistingVaultArtifacts()) return true
    val children = dir.listFiles()
    return children == null || children.isNotEmpty()
  }

  private fun checkBackupCompatibilityLocked(
    registry: VaultRegistry,
    vaultId: ByteArray,
    backupMode: SecurityMode,
    allowFortressDowngradeToStandard: Boolean,
    checkFreeSlot: Boolean,
  ): BackupError? {
    if (registry.hasVaultWithIdLocked(vaultId)) {
      return BackupError.VAULT_ID_ALREADY_INSTALLED
    }
    if (backupMode == SecurityMode.STANDARD && registry.hasVaultWithModeLocked(SecurityMode.STANDARD)) {
      return BackupError.VAULT_TYPE_ALREADY_EXISTS
    }
    if (backupMode == SecurityMode.HARDWARE_BOUND) {
      if (allowFortressDowngradeToStandard && registry.hasVaultWithModeLocked(SecurityMode.STANDARD)) {
        return BackupError.CONVERSION_BLOCKED_STANDARD_EXISTS
      }
      if (!allowFortressDowngradeToStandard && registry.hasVaultWithModeLocked(SecurityMode.HARDWARE_BOUND)) {
        return BackupError.VAULT_TYPE_ALREADY_EXISTS
      }
    }
    if (checkFreeSlot && registry.findFreeSlot() == null) {
      return BackupError.VAULT_ALREADY_EXISTS
    }
    return null
  }

  fun saveLastTestRestoreTimestamp(session: VaultSession, vaultDir: File, epochMs: Long): Boolean {
    if (!session.isActive) return false
    if (VaultRepository(vaultDir, engine).verifySessionMatchesRepository(session) != null) return false
    val payload = ByteBuffer.allocate(Long.SIZE_BYTES).putLong(epochMs).array()
    val vaultId = session.copyVaultId()
    val ad = AssociatedDataBuilder.build(
      AssociatedDataContext(
        formatVersion = VaultConstants.FORMAT_VERSION,
        purpose = AdPurpose.SMALL_DATA,
        vaultId = vaultId,
        securityMode = session.securityMode,
      ),
    )
    return try {
      val encrypted = session.useBackupManifestKey { key ->
        engine.encryptSmall(key, payload, ad)
      }
      AtomicFileWriter.writeAtomically(
        File(vaultDir, VaultConstants.BACKUP_TEST_TS_FILE_NAME),
        encrypted,
      )
      true
    } catch (_: IOException) {
      false
    } catch (_: IllegalStateException) {
      false
    } finally {
      MemoryWipe.zero(payload)
    }
  }

  fun loadLastTestRestoreTimestamp(session: VaultSession, vaultDir: File): Long? {
    if (!session.isActive) return null
    if (VaultRepository(vaultDir, engine).verifySessionMatchesRepository(session) != null) return null
    val file = File(vaultDir, VaultConstants.BACKUP_TEST_TS_FILE_NAME)
    if (!file.exists() || !file.isFile) return null
    val ciphertext = AtomicFileWriter.readBounded(file, 1024) ?: return null
    return try {
      val ad = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = VaultConstants.FORMAT_VERSION,
          purpose = AdPurpose.SMALL_DATA,
          vaultId = session.copyVaultId(),
          securityMode = session.securityMode,
        ),
      )
      val plain = when (
        val dec = session.useBackupManifestKey { key ->
          engine.decryptSmall(key, ciphertext, ad)
        }
      ) {
        is CryptoResult.Success -> dec.value
        is CryptoResult.Failure -> return null
      }
      try {
        if (plain.size != Long.SIZE_BYTES) null else ByteBuffer.wrap(plain).long
      } finally {
        MemoryWipe.zero(plain)
      }
    } catch (_: IllegalStateException) {
      null
    }
  }

  fun cleanupAbandonedStagingDirs(parentDir: File) {
    val entries = parentDir.listFiles() ?: return
    for (entry in entries) {
      if (entry.isDirectory && entry.name.startsWith(VaultConstants.BACKUP_STAGING_PREFIX)) {
        entry.deleteRecursively()
      }
    }
  }

  private fun openHeaderAndManifestWithRecovery(
    input: InputStream,
    recoveryCodeInput: CharArray,
  ): BackupResult<OpenedBackup> {
    val header = when (val res = BackupHeader.readFrom(input)) {
      is CryptoResult.Success -> res.value
      is CryptoResult.Failure -> return BackupResult.Failure(res.reason.toBackupFileError())
    }
    if (header.securityMode != SecurityMode.STANDARD &&
      header.securityMode != SecurityMode.HARDWARE_BOUND
    ) {
      return BackupResult.Failure(BackupError.CORRUPTED_OR_INVALID_BACKUP)
    }

    val recoverySecret = when (val dec = engine.decodeAndVerifyRecoveryCode(recoveryCodeInput)) {
      is CryptoResult.Success -> dec.value
      is CryptoResult.Failure -> return BackupResult.Failure(BackupError.WRONG_RECOVERY_CODE)
    }

    var vmk: ByteArray? = null
    return try {
      vmk = when (val openRes = engine.openVmkWithRecoveryCode(header.recoveryEnvelope, recoverySecret)) {
        is CryptoResult.Success -> openRes.value
        is CryptoResult.Failure -> return BackupResult.Failure(BackupError.WRONG_RECOVERY_CODE)
      }
      val derivedKeys = engine.deriveVaultKeys(vmk)

      val manifestCiphertext = readBoundedLengthPrefixedBytes(input, VaultConstants.MAX_BACKUP_MANIFEST_BYTES)
      if (manifestCiphertext == null) {
        derivedKeys.close()
        return BackupResult.Failure(BackupError.CORRUPTED_OR_INVALID_BACKUP)
      }

      val manifestAd = buildManifestAd(header.formatVersion, header.vaultId, header.securityMode)
      val manifestPlaintext = when (
        val dec = engine.decryptSmall(derivedKeys.backupManifestKey, manifestCiphertext, manifestAd)
      ) {
        is CryptoResult.Success -> dec.value
        is CryptoResult.Failure -> {
          derivedKeys.close()
          return BackupResult.Failure(BackupError.CORRUPTED_OR_INVALID_BACKUP)
        }
      }

      val manifest = try {
        when (val parsed = BackupManifest.decode(manifestPlaintext, engine::expectedStreamCiphertextLength)) {
          is CryptoResult.Success -> parsed.value
          is CryptoResult.Failure -> {
            derivedKeys.close()
            return BackupResult.Failure(parsed.reason.toBackupFileError())
          }
        }
      } finally {
        MemoryWipe.zero(manifestPlaintext)
      }

      val vmkCopy = vmk.copyOf()
      BackupResult.Success(
        OpenedBackup(
          header = header,
          manifest = manifest,
          vmk = vmkCopy,
          derivedKeys = derivedKeys,
        ),
      )
    } finally {
      MemoryWipe.zero(recoverySecret)
      MemoryWipe.zero(vmk)
    }
  }

  private fun CryptoErrorReason.toBackupFileError(): BackupError =
    if (this == CryptoErrorReason.NEWER_VERSION) BackupError.NEWER_VERSION else BackupError.CORRUPTED_OR_INVALID_BACKUP

  private fun verifyObjectDecryptsToEnd(
    opened: OpenedBackup,
    item: VaultItemMetadata,
    ciphertext: ByteArray,
  ): Boolean {
    var dek: ByteArray? = null
    var decrypted: ByteArray? = null
    return try {
      val wrapCtx = AssociatedDataContext(
        formatVersion = opened.header.formatVersion,
        purpose = AdPurpose.DEK_WRAP,
        vaultId = opened.header.vaultId,
        securityMode = opened.header.securityMode,
        objectId = item.objectId,
      )
      dek = when (val res = engine.unwrapDek(opened.derivedKeys.dekWrapKey, item.wrappedDek, wrapCtx)) {
        is CryptoResult.Success -> res.value
        is CryptoResult.Failure -> return false
      }
      val streamAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = opened.header.formatVersion,
          purpose = AdPurpose.FILE_STREAM,
          vaultId = opened.header.vaultId,
          securityMode = opened.header.securityMode,
          objectId = item.objectId,
        ),
      )
      decrypted = when (val dec = engine.decryptStream(dek, ciphertext.inputStream(), streamAd)) {
        is CryptoResult.Success -> dec.value
        is CryptoResult.Failure -> return false
      }
      decrypted.size.toLong() == item.plaintextSizeBytes
    } finally {
      MemoryWipe.zero(dek)
      MemoryWipe.zero(decrypted)
    }
  }

  /**
   * Used exclusively during an explicitly confirmed Fortress -> Standard backup restore downgrade.
   * Decrypts the object completely in memory under `HARDWARE_BOUND`, re-encrypts directly to
   * [outFile] with a fresh DEK under `STANDARD`, and re-wraps the new DEK under `STANDARD`.
   * Never writes plaintext to disk.
   */
  private fun reencryptObjectInMemoryForStandard(
    opened: OpenedBackup,
    item: VaultItemMetadata,
    ciphertext: ByteArray,
    outFile: File,
  ): VaultItemMetadata? {
    var oldDek: ByteArray? = null
    var newDek: ByteArray? = null
    var decrypted: ByteArray? = null
    return try {
      val oldWrapCtx = AssociatedDataContext(
        formatVersion = opened.header.formatVersion,
        purpose = AdPurpose.DEK_WRAP,
        vaultId = opened.header.vaultId,
        securityMode = opened.header.securityMode,
        objectId = item.objectId,
      )
      oldDek = when (val res = engine.unwrapDek(opened.derivedKeys.dekWrapKey, item.wrappedDek, oldWrapCtx)) {
        is CryptoResult.Success -> res.value
        is CryptoResult.Failure -> return null
      }
      val oldStreamAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = opened.header.formatVersion,
          purpose = AdPurpose.FILE_STREAM,
          vaultId = opened.header.vaultId,
          securityMode = opened.header.securityMode,
          objectId = item.objectId,
        ),
      )
      decrypted = when (val dec = engine.decryptStream(oldDek, ciphertext.inputStream(), oldStreamAd)) {
        is CryptoResult.Success -> dec.value
        is CryptoResult.Failure -> return null
      }
      if (decrypted.size.toLong() != item.plaintextSizeBytes) return null

      newDek = engine.generateDek()
      val newWrapCtx = AssociatedDataContext(
        formatVersion = opened.header.formatVersion,
        purpose = AdPurpose.DEK_WRAP,
        vaultId = opened.header.vaultId,
        securityMode = SecurityMode.STANDARD,
        objectId = item.objectId,
      )
      val newWrappedDek = when (val w = engine.wrapDek(opened.derivedKeys.dekWrapKey, newDek, newWrapCtx)) {
        is CryptoResult.Success -> w.value
        is CryptoResult.Failure -> return null
      }
      val newStreamAd = AssociatedDataBuilder.build(
        AssociatedDataContext(
          formatVersion = opened.header.formatVersion,
          purpose = AdPurpose.FILE_STREAM,
          vaultId = opened.header.vaultId,
          securityMode = SecurityMode.STANDARD,
          objectId = item.objectId,
        ),
      )
      val expectedLen = engine.expectedStreamCiphertextLength(decrypted.size.toLong())
      FileOutputStream(outFile).use { fos ->
        val nonClosingOut = object : OutputStream() {
          override fun write(b: Int) = fos.write(b)
          override fun write(b: ByteArray, off: Int, len: Int) = fos.write(b, off, len)
          override fun flush() = fos.flush()
          override fun close() {
            // Keep underlying FileOutputStream open so fd.sync() runs before closing.
          }
        }
        val encRes = engine.encryptStream(newDek, decrypted.inputStream(), nonClosingOut, newStreamAd)
        if (encRes !is CryptoResult.Success || encRes.value != item.plaintextSizeBytes) {
          return null
        }
        fos.flush()
        fos.fd.sync()
      }
      if (outFile.length() != expectedLen) return null
      VaultItemMetadata(
        objectId = item.objectId,
        wrappedDek = newWrappedDek,
        name = item.name,
        type = item.type,
        mimeType = item.mimeType,
        plaintextSizeBytes = item.plaintextSizeBytes,
        createdAtEpochMs = item.createdAtEpochMs,
        updatedAtEpochMs = item.updatedAtEpochMs,
        ciphertextLengthBytes = expectedLen,
        folder = item.folder,
        isFavourite = item.isFavourite,
        isPinned = item.isPinned,
        trashedAtEpochMs = item.trashedAtEpochMs,
      )
    } finally {
      MemoryWipe.zero(oldDek)
      MemoryWipe.zero(newDek)
      MemoryWipe.zero(decrypted)
    }
  }

  private fun readExactObjectBytes(
    input: InputStream,
    expectedLength: Long,
    isCancelled: () -> Boolean,
  ): ByteArray? {
    if (expectedLength < 0L || expectedLength > VaultConstants.MAX_BACKUP_OBJECT_BYTES) return null
    val sizeInt = expectedLength.toInt()
    val result = ByteArray(sizeInt)
    var offset = 0
    while (offset < sizeInt) {
      if (isCancelled()) return null
      val chunk = minOf(STREAM_BUFFER_SIZE, sizeInt - offset)
      val n = input.read(result, offset, chunk)
      if (n == -1) return null
      offset += n
    }
    return result
  }

  private inline fun <T> runBackupIoSafely(block: () -> BackupResult<T>): BackupResult<T> {
    return try {
      block()
    } catch (e: CancellationException) {
      throw e
    } catch (_: IOException) {
      BackupResult.Failure(BackupError.IO_ERROR)
    } catch (_: SecurityException) {
      BackupResult.Failure(BackupError.IO_ERROR)
    } catch (_: IllegalArgumentException) {
      BackupResult.Failure(BackupError.IO_ERROR)
    } catch (_: IllegalStateException) {
      BackupResult.Failure(BackupError.IO_ERROR)
    } catch (_: OutOfMemoryError) {
      BackupResult.Failure(BackupError.IO_ERROR)
    }
  }

  private fun readExactBytes(input: InputStream, length: Int): ByteArray? {
    if (length < 0) return null
    val buf = ByteArray(length)
    var offset = 0
    while (offset < length) {
      val n = input.read(buf, offset, length - offset)
      if (n == -1) return null
      offset += n
    }
    return buf
  }

  private fun readBoundedLengthPrefixedBytes(input: InputStream, maxBytes: Int): ByteArray? {
    return try {
      val data = DataInputStream(input)
      val len = data.readInt()
      if (len <= 0 || len > maxBytes) return null
      val buf = ByteArray(len)
      data.readFully(buf)
      buf
    } catch (_: EOFException) {
      null
    } catch (_: IOException) {
      null
    }
  }

  private fun hashFileSha256(
    file: File,
    expectedLength: Long,
    session: VaultSession,
    isCancelled: () -> Boolean,
  ): ByteArray? {
    val hasher = Sha256Hasher()
    val buf = ByteArray(STREAM_BUFFER_SIZE)
    var total = 0L
    return try {
      FileInputStream(file).use { fis ->
        while (true) {
          if (!session.isActive || isCancelled()) return null
          val n = fis.read(buf)
          if (n == -1) break
          total += n
          if (total > expectedLength) return null
          hasher.update(buf, 0, n)
        }
      }
      if (total != expectedLength) null else hasher.finish()
    } catch (_: IOException) {
      null
    }
  }

  private fun buildManifestAd(
    formatVersion: Int,
    vaultId: ByteArray,
    securityMode: com.aegisvault.app.crypto.SecurityMode,
  ): ByteArray {
    return AssociatedDataBuilder.build(
      AssociatedDataContext(
        formatVersion = formatVersion,
        purpose = AdPurpose.BACKUP_MANIFEST,
        vaultId = vaultId,
        securityMode = securityMode,
      ),
    )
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

  private class OpenedBackup(
    val header: BackupHeader,
    val manifest: BackupManifest,
    val vmk: ByteArray,
    val derivedKeys: com.aegisvault.app.crypto.DerivedVaultKeys,
  ) : java.io.Closeable {
    override fun close() {
      MemoryWipe.zero(vmk)
      derivedKeys.close()
    }
  }

  companion object {
    private const val STREAM_BUFFER_SIZE = 64 * 1024
    private const val HEX_CHARS = "0123456789abcdef"

    fun suggestedBackupFileName(securityMode: SecurityMode, datePart: String): String {
      val typeSlug = when (securityMode) {
        SecurityMode.HARDWARE_BOUND -> "fortress"
        else -> "blackbox"
      }
      return "aegisvault-$typeSlug-backup-$datePart${VaultConstants.BACKUP_FILE_EXTENSION}"
    }
  }
}
