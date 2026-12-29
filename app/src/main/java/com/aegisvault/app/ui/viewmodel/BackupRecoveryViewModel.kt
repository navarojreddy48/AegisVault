package com.aegisvault.app.ui.viewmodel

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.BackupError
import com.aegisvault.app.vault.BackupPreview
import com.aegisvault.app.vault.BackupProgress
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultHealthReport
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSessionManager
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RotateRecoveryStep {
  NONE,
  REAUTH,
  DISPLAY_CODE,
  VERIFY_GROUPS,
}

enum class TestRestoreStep {
  NONE,
  ENTER_CODE,
  VERIFYING,
}

data class BackupRecoveryUiState(
  val lastTestRestoreEpochMs: Long? = null,
  // Create backup state
  val isCreatingBackup: Boolean = false,
  val backupProgress: BackupProgress? = null,
  val backupStatusRes: Int? = null,
  val backupStatusIsError: Boolean = false,
  val backupPreview: BackupPreview? = null,
  // Not empty: these files are damaged, and [healthyCount] others can still be backed up.
  val damagedNames: List<String> = emptyList(),
  val healthyCount: Int = 0,
  // Vault health check
  val isCheckingHealth: Boolean = false,
  val healthDone: Int = 0,
  val healthTotal: Int = 0,
  val healthReport: VaultHealthReport? = null,
  val healthErrorRes: Int? = null,
  // Test restore state
  val testDamagedNames: List<String> = emptyList(),
  val testHealthyCount: Int = 0,
  val testRestoreStep: TestRestoreStep = TestRestoreStep.NONE,
  val testRecoveryInput: String = "",
  val showTestRecoveryInput: Boolean = false,
  val testRestoreProgress: BackupProgress? = null,
  val testRestoreErrorRes: Int? = null,
  val testRestorePreview: BackupPreview? = null,
  val testRestoreSucceeded: Boolean = false,
  val testRestoreOtherVault: Boolean = false,
  // New recovery code state
  val rotateStep: RotateRecoveryStep = RotateRecoveryStep.NONE,
  val rotatePassphraseInput: String = "",
  val showRotatePassphrase: Boolean = false,
  val isRotating: Boolean = false,
  val rotateErrorRes: Int? = null,
  val newRecoveryGroups: List<String> = emptyList(),
  val challengeGroupIndices: List<Int> = emptyList(),
  val challengeInputs: List<String> = listOf("", "", ""),
  val rotateSuccessMessage: Boolean = false,
)

class BackupRecoveryViewModel(
  private val backupManager: VaultBackupManager = VaultBackupManager(),
) : ViewModel() {
  private val _uiState = MutableStateFlow(BackupRecoveryUiState())
  val uiState: StateFlow<BackupRecoveryUiState> = _uiState.asStateFlow()

  private val clearEpoch = AtomicInteger(0)
  private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val backupCancelled = AtomicBoolean(false)
  private val testRestoreCancelled = AtomicBoolean(false)
  private var activeBackupUri: Uri? = null
  private var activeContentResolver: ContentResolver? = null
  private var pendingTestUri: Uri? = null
  private var pendingRecoveryRotation: VaultRepository.PendingRecoveryRotation? = null

  fun loadLastTestRestoreDate(repository: VaultRepository, session: VaultSession) {
    val epoch = clearEpoch.get()
    if (!session.isActive) return
    viewModelScope.launch {
      val ts = withContext(Dispatchers.IO) {
        backupManager.loadLastTestRestoreTimestamp(session, repository.vaultDirForBackup())
      }
      if (isStillValid(session, epoch)) {
        _uiState.update { it.copy(lastTestRestoreEpochMs = ts) }
      }
    }
  }

  fun startBackup(
    uri: Uri,
    contentResolver: ContentResolver,
    repository: VaultRepository,
    session: VaultSession,
    sessionManager: VaultSessionManager,
    skipDamagedItems: Boolean = false,
  ) {
    if (_uiState.value.isCreatingBackup || _uiState.value.isCheckingHealth || !session.isActive) return
    val epoch = clearEpoch.get()
    backupCancelled.set(false)
    activeBackupUri = uri
    activeContentResolver = contentResolver
    sessionManager.setBackupInProgress(true)

    _uiState.update {
      it.copy(
        isCreatingBackup = true,
        backupProgress = BackupProgress(completedObjects = 0, totalObjects = 0, isVerifying = false),
        backupStatusRes = null,
        backupStatusIsError = false,
        backupPreview = null,
        damagedNames = emptyList(),
        healthyCount = 0,
      )
    }

    viewModelScope.launch {
      var waitingForAnswer = false
      try {
        val result = backupManager.createAndVerifyBackupAsync(
          repository = repository,
          session = session,
          outputStreamProvider = { com.aegisvault.app.platform.openTruncatingOutputStream(contentResolver, uri) },
          verifyInputStreamProvider = { contentResolver.openInputStream(uri) },
          isCancelled = { backupCancelled.get() || !isStillValid(session, epoch) },
          onProgress = { progress ->
            if (isStillValid(session, epoch)) {
              _uiState.update { it.copy(backupProgress = progress) }
            }
          },
          skipDamagedItems = skipDamagedItems,
        )
        when (result) {
          is BackupResult.Success -> {
            if (!isStillValid(session, epoch)) {
              deleteDocumentQuietly(contentResolver, uri)
              return@launch
            }
            if (result.value.skippedNames.isNotEmpty()) {
              withContext(Dispatchers.IO) { markIncomplete(contentResolver, uri, result.value.createdAtEpochMs) }
              if (!isStillValid(session, epoch)) return@launch
            }
            _uiState.update {
              it.copy(
                isCreatingBackup = false,
                backupProgress = null,
                backupPreview = result.value,
                backupStatusRes = if (result.value.skippedNames.isEmpty()) {
                  R.string.backup_create_success
                } else {
                  R.string.backup_create_success_incomplete
                },
                backupStatusIsError = result.value.skippedNames.isNotEmpty(),
              )
            }
          }
          is BackupResult.Failure -> {
            if (result.damagedNames.isNotEmpty() && result.healthyCount > 0 && isStillValid(session, epoch)) {
              // Keep the still empty file while the user decides. Locking or cancelling deletes it.
              waitingForAnswer = true
              _uiState.update {
                it.copy(
                  isCreatingBackup = false,
                  backupProgress = null,
                  damagedNames = result.damagedNames,
                  healthyCount = result.healthyCount,
                )
              }
              return@launch
            }
            val deleted = deleteDocumentQuietly(contentResolver, uri)
            if (!isStillValid(session, epoch)) return@launch
            val errRes = when (result.error) {
              BackupError.CANCELLED, BackupError.VAULT_LOCKED -> R.string.backup_create_cancelled
              BackupError.RECOVERY_PART_DAMAGED -> R.string.backup_create_failed_recovery_part
              BackupError.DAMAGED_SOURCE_ITEM -> R.string.backup_create_failed_damaged
              else -> if (deleted) R.string.backup_create_failed_deleted else R.string.backup_create_failed_manual_delete
            }
            _uiState.update {
              it.copy(
                isCreatingBackup = false,
                backupProgress = null,
                backupPreview = null,
                backupStatusRes = errRes,
                backupStatusIsError = true,
              )
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        val deleted = deleteDocumentQuietly(contentResolver, uri)
        if (!isStillValid(session, epoch)) return@launch
        _uiState.update {
          it.copy(
            isCreatingBackup = false,
            backupProgress = null,
            backupPreview = null,
            backupStatusRes = if (deleted) R.string.backup_create_failed_deleted else R.string.backup_create_failed_manual_delete,
            backupStatusIsError = true,
          )
        }
      } finally {
        if (activeBackupUri == uri && !waitingForAnswer) {
          activeBackupUri = null
          activeContentResolver = null
        }
        sessionManager.setBackupInProgress(false)
      }
    }
  }

  /** Continues into the file the user already chose, leaving out the damaged items just listed. */
  fun backupHealthyItems(repository: VaultRepository, session: VaultSession, sessionManager: VaultSessionManager) {
    val uri = activeBackupUri ?: return
    val resolver = activeContentResolver ?: return
    if (_uiState.value.damagedNames.isEmpty()) return
    startBackup(uri, resolver, repository, session, sessionManager, skipDamagedItems = true)
  }

  fun dismissDamagedBackup() {
    val uri = activeBackupUri
    val resolver = activeContentResolver
    activeBackupUri = null
    activeContentResolver = null
    _uiState.update {
      it.copy(
        damagedNames = emptyList(),
        healthyCount = 0,
        backupStatusRes = R.string.backup_create_cancelled,
        backupStatusIsError = true,
      )
    }
    if (uri != null && resolver != null) cleanupScope.launch { deleteDocumentQuietly(resolver, uri) }
  }

  /** Puts "incomplete" in the file name, where the storage app allows renaming. */
  private fun markIncomplete(resolver: ContentResolver, uri: Uri, createdAtEpochMs: Long) {
    try {
      val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(createdAtEpochMs))
      DocumentsContract.renameDocument(resolver, uri, "aegisvault-incomplete-backup-$day.aegisbackup")
    } catch (_: Exception) {
      // The result message still says that the backup is incomplete.
    }
  }

  fun checkHealth(repository: VaultRepository, session: VaultSession, sessionManager: VaultSessionManager) {
    val state = _uiState.value
    if (state.isCheckingHealth || state.isCreatingBackup || !session.isActive) return
    val epoch = clearEpoch.get()
    _uiState.update {
      it.copy(isCheckingHealth = true, healthDone = 0, healthTotal = 0, healthReport = null, healthErrorRes = null)
    }
    sessionManager.setBackupInProgress(true)
    viewModelScope.launch {
      try {
        val result = withContext(Dispatchers.IO) {
          repository.checkHealth(
            session = session,
            isCancelled = { !isStillValid(session, epoch) },
            onProgress = { done, total ->
              if (isStillValid(session, epoch)) {
                _uiState.update { it.copy(healthDone = done, healthTotal = total) }
              }
            },
          )
        }
        if (!isStillValid(session, epoch)) return@launch
        _uiState.update {
          when (result) {
            is VaultOperationResult.Success -> it.copy(isCheckingHealth = false, healthReport = result.value)
            is VaultOperationResult.Failure ->
              it.copy(isCheckingHealth = false, healthErrorRes = R.string.health_failed)
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: OutOfMemoryError) {
        if (isStillValid(session, epoch)) {
          _uiState.update { it.copy(isCheckingHealth = false, healthErrorRes = R.string.health_failed) }
        }
      } finally {
        sessionManager.setBackupInProgress(false)
      }
    }
  }

  fun cancelBackup() {
    backupCancelled.set(true)
  }

  fun onBackupPickerUnavailable() {
    _uiState.update {
      it.copy(
        backupStatusRes = R.string.backup_picker_unavailable,
        backupStatusIsError = true,
      )
    }
  }

  // Test restore flow (writes nothing)
  fun onTestRestoreFilePicked(uri: Uri) {
    pendingTestUri = uri
    testRestoreCancelled.set(false)
    _uiState.update {
      it.copy(
        testRestoreStep = TestRestoreStep.ENTER_CODE,
        testRecoveryInput = "",
        showTestRecoveryInput = false,
        testRestoreErrorRes = null,
        testDamagedNames = emptyList(),
        testRestorePreview = null,
        testRestoreSucceeded = false,
        testRestoreOtherVault = false,
        testRestoreProgress = null,
      )
    }
  }

  fun updateTestRecoveryInput(value: String) {
    _uiState.update { it.copy(testRecoveryInput = value, testRestoreErrorRes = null, testDamagedNames = emptyList()) }
  }

  fun toggleShowTestRecoveryInput() {
    _uiState.update { it.copy(showTestRecoveryInput = !it.showTestRecoveryInput) }
  }

  fun dismissTestRestoreDialog() {
    if (_uiState.value.testRestoreStep == TestRestoreStep.VERIFYING) {
      testRestoreCancelled.set(true)
      return
    }
    pendingTestUri = null
    _uiState.update {
      it.copy(
        testRestoreStep = TestRestoreStep.NONE,
        testRecoveryInput = "",
        showTestRecoveryInput = false,
        testRestoreErrorRes = null,
        testRestoreProgress = null,
      )
    }
  }

  fun runTestRestore(
    contentResolver: ContentResolver,
    repository: VaultRepository,
    session: VaultSession,
  ) {
    val uri = pendingTestUri ?: return
    val current = _uiState.value
    if (current.testRestoreStep == TestRestoreStep.VERIFYING || !session.isActive) return

    val epoch = clearEpoch.get()
    val codeChars = current.testRecoveryInput.toCharArray()
    testRestoreCancelled.set(false)
    _uiState.update {
      it.copy(
        testRestoreStep = TestRestoreStep.VERIFYING,
        testRestoreErrorRes = null,
        testDamagedNames = emptyList(),
        testHealthyCount = 0,
        testRestoreProgress = BackupProgress(0, 0, isVerifying = true),
        testRestoreSucceeded = false,
        testRestoreOtherVault = false,
      )
    }

    val expectedVaultId = try {
      session.copyVaultId()
    } catch (_: IllegalStateException) {
      _uiState.update {
        it.copy(
          testRestoreStep = TestRestoreStep.ENTER_CODE,
          testRestoreProgress = null,
          testRestoreErrorRes = R.string.backup_test_failed,
        )
      }
      MemoryWipe.zero(codeChars)
      return
    }

    viewModelScope.launch {
      try {
        val result = backupManager.verifyBackupForTestRestoreAsync(
          inputStreamProvider = { contentResolver.openInputStream(uri) },
          recoveryCodeInput = codeChars,
          expectedVaultId = expectedVaultId,
          isCancelled = { testRestoreCancelled.get() || !isStillValid(session, epoch) },
          onProgress = { progress ->
            if (isStillValid(session, epoch)) {
              _uiState.update { it.copy(testRestoreProgress = progress) }
            }
          },
        )
        if (!isStillValid(session, epoch)) return@launch
        when (result) {
          is BackupResult.Success -> {
            if (result.value.belongsToOtherVault) {
              // Valid backup, but belongs to another vault: do NOT record last test date.
              pendingTestUri = null
              _uiState.update {
                it.copy(
                  testRestoreStep = TestRestoreStep.NONE,
                  testRecoveryInput = "",
                  showTestRecoveryInput = false,
                  testRestoreProgress = null,
                  testRestorePreview = result.value,
                  testRestoreSucceeded = false,
                  testRestoreOtherVault = true,
                  testRestoreErrorRes = R.string.backup_test_other_vault,
                )
              }
              return@launch
            }
            val now = System.currentTimeMillis()
            val saved = withContext(Dispatchers.IO) {
              backupManager.saveLastTestRestoreTimestamp(session, repository.vaultDirForBackup(), now)
            }
            if (!isStillValid(session, epoch)) return@launch
            pendingTestUri = null
            _uiState.update {
              it.copy(
                lastTestRestoreEpochMs = if (saved) now else it.lastTestRestoreEpochMs,
                testRestoreStep = TestRestoreStep.NONE,
                testRecoveryInput = "",
                showTestRecoveryInput = false,
                testRestoreProgress = null,
                testRestorePreview = result.value,
                testRestoreSucceeded = true,
                testRestoreOtherVault = false,
                testRestoreErrorRes = null,
              )
            }
          }
          is BackupResult.Failure -> {
            val errRes = when (result.error) {
              BackupError.WRONG_RECOVERY_CODE -> R.string.backup_test_wrong_code
              BackupError.IO_ERROR -> R.string.backup_test_open_failed
              BackupError.NEWER_VERSION -> R.string.backup_error_newer_version
              BackupError.CORRUPTED_OR_INVALID_BACKUP -> if (result.damagedNames.isNotEmpty()) {
                R.string.backup_test_some_damaged
              } else {
                R.string.backup_test_failed
              }
              else -> R.string.backup_test_failed
            }
            _uiState.update {
              it.copy(
                testRestoreStep = TestRestoreStep.ENTER_CODE,
                testRestoreProgress = null,
                testRestoreErrorRes = errRes,
                testDamagedNames = result.damagedNames,
                testHealthyCount = result.healthyCount,
                testRestoreSucceeded = false,
                testRestoreOtherVault = false,
              )
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        if (isStillValid(session, epoch)) {
          _uiState.update {
            it.copy(
              testRestoreStep = TestRestoreStep.ENTER_CODE,
              testRestoreProgress = null,
              testRestoreErrorRes = R.string.backup_test_open_failed,
              testRestoreSucceeded = false,
              testRestoreOtherVault = false,
            )
          }
        }
      } catch (_: OutOfMemoryError) {
        if (isStillValid(session, epoch)) {
          _uiState.update {
            it.copy(
              testRestoreStep = TestRestoreStep.ENTER_CODE,
              testRestoreProgress = null,
              testRestoreErrorRes = R.string.backup_test_open_failed,
              testRestoreSucceeded = false,
              testRestoreOtherVault = false,
            )
          }
        }
      } finally {
        MemoryWipe.zero(codeChars)
      }
    }
  }

  // New recovery code rotation (passphrase-gated, staged in memory until 3 groups are confirmed)
  fun openRotateRecoveryDialog() {
    clearPendingRotation()
    _uiState.update {
      it.copy(
        rotateStep = RotateRecoveryStep.REAUTH,
        rotatePassphraseInput = "",
        showRotatePassphrase = false,
        isRotating = false,
        rotateErrorRes = null,
        rotateSuccessMessage = false,
        newRecoveryGroups = emptyList(),
        challengeGroupIndices = emptyList(),
        challengeInputs = listOf("", "", ""),
      )
    }
  }

  fun updateRotatePassphrase(value: String) {
    _uiState.update { it.copy(rotatePassphraseInput = value, rotateErrorRes = null) }
  }

  fun toggleShowRotatePassphrase() {
    _uiState.update { it.copy(showRotatePassphrase = !it.showRotatePassphrase) }
  }

  fun submitRotateReauth(
    repository: VaultRepository,
    session: VaultSession,
    tracker: UnlockBackoffTracker,
  ) {
    val state = _uiState.value
    if (state.isRotating || !session.isActive) return
    if (tracker.isCoolingDown()) {
      _uiState.update { it.copy(rotatePassphraseInput = "", rotateErrorRes = R.string.passphrase_wait_error) }
      return
    }
    val epoch = clearEpoch.get()
    val passChars = state.rotatePassphraseInput.toCharArray()
    _uiState.update { it.copy(isRotating = true, rotateErrorRes = null) }

    viewModelScope.launch {
      try {
        when (val res = repository.prepareRecoveryCodeRotationAsync(passChars)) {
          is VaultOperationResult.Success -> {
            if (!isStillValid(session, epoch)) {
              res.value.wipe()
              return@launch
            }
            clearPendingRotation()
            pendingRecoveryRotation = res.value
            val groups = repository.formatRecoveryGroups(res.value.recoveryCodeChars)
            val chosen = (0 until groups.size).shuffled().take(3).sorted()
            _uiState.update {
              it.copy(
                rotateStep = RotateRecoveryStep.DISPLAY_CODE,
                rotatePassphraseInput = "",
                showRotatePassphrase = false,
                isRotating = false,
                rotateErrorRes = null,
                newRecoveryGroups = groups,
                challengeGroupIndices = chosen,
                challengeInputs = listOf("", "", ""),
              )
            }
          }
          is VaultOperationResult.Failure -> {
            if (res.error == VaultError.UNLOCK_FAILED) tracker.recordFailure()
            if (!isStillValid(session, epoch)) return@launch
            val errRes = when (res.error) {
              VaultError.UNLOCK_FAILED -> R.string.backup_rotate_reauth_error
              VaultError.HARDWARE_KEY_TEMPORARY_ERROR -> R.string.unlock_error_hardware_key_temporary
              VaultError.HARDWARE_KEY_MISMATCH -> R.string.unlock_error_hardware_key_mismatch
              VaultError.HARDWARE_KEY_UNAVAILABLE -> R.string.unlock_error_hardware_key_missing
              else -> R.string.backup_generic_error
            }
            _uiState.update {
              it.copy(
                isRotating = false,
                rotatePassphraseInput = "",
                rotateErrorRes = errRes,
              )
            }
          }
        }
      } finally {
        MemoryWipe.zero(passChars)
      }
    }
  }

  fun proceedToRotateVerify() {
    _uiState.update { it.copy(rotateStep = RotateRecoveryStep.VERIFY_GROUPS, rotateErrorRes = null) }
  }

  fun returnToRotateDisplay() {
    _uiState.update { it.copy(rotateStep = RotateRecoveryStep.DISPLAY_CODE, rotateErrorRes = null) }
  }

  fun updateRotateChallengeInput(position: Int, value: String) {
    _uiState.update { state ->
      val updated = state.challengeInputs.toMutableList()
      if (position in updated.indices) {
        updated[position] = value
      }
      state.copy(challengeInputs = updated, rotateErrorRes = null)
    }
  }

  fun verifyRotateAndFinish(repository: VaultRepository, session: VaultSession) {
    val state = _uiState.value
    val pending = pendingRecoveryRotation ?: return
    if (state.isRotating || !session.isActive) return
    val epoch = clearEpoch.get()
    val expectedGroups = state.newRecoveryGroups
    val indices = state.challengeGroupIndices
    val inputs = state.challengeInputs

    if (indices.size != 3 || inputs.size != 3) {
      _uiState.update { it.copy(rotateErrorRes = R.string.backup_rotate_verify_error) }
      return
    }
    val allMatch = indices.indices.all { i ->
      val raw = inputs[i].toCharArray()
      val normalized = try {
        repository.normalizeRecoveryGroup(raw)
      } finally {
        MemoryWipe.zero(raw)
      }
      if (normalized == null || normalized.size != 4) {
        MemoryWipe.zero(normalized)
        false
      } else {
        try {
          val expected = expectedGroups[indices[i]].toCharArray()
          try {
            normalized.contentEquals(expected)
          } finally {
            MemoryWipe.zero(expected)
          }
        } finally {
          MemoryWipe.zero(normalized)
        }
      }
    }

    if (!allMatch) {
      _uiState.update { it.copy(rotateErrorRes = R.string.backup_rotate_verify_error) }
      return
    }

    _uiState.update { it.copy(isRotating = true, rotateErrorRes = null) }
    viewModelScope.launch {
      val commitRes = repository.commitRecoveryCodeRotationAsync(session, pending)
      if (!isStillValid(session, epoch)) {
        pending.wipe()
        return@launch
      }
      when (commitRes) {
        is VaultOperationResult.Success -> {
          clearPendingRotation()
          _uiState.update {
            it.copy(
              isRotating = false,
              rotateStep = RotateRecoveryStep.NONE,
              newRecoveryGroups = emptyList(),
              challengeGroupIndices = emptyList(),
              challengeInputs = listOf("", "", ""),
              rotateSuccessMessage = true,
              rotateErrorRes = null,
            )
          }
        }
        is VaultOperationResult.Failure -> {
          _uiState.update {
            it.copy(
              isRotating = false,
              rotateErrorRes = R.string.backup_generic_error,
            )
          }
        }
      }
    }
  }

  fun dismissRotateDialog() {
    if (_uiState.value.isRotating) return
    clearPendingRotation()
    _uiState.update {
      it.copy(
        rotateStep = RotateRecoveryStep.NONE,
        rotatePassphraseInput = "",
        showRotatePassphrase = false,
        rotateErrorRes = null,
        newRecoveryGroups = emptyList(),
        challengeGroupIndices = emptyList(),
        challengeInputs = listOf("", "", ""),
      )
    }
  }

  fun clearTypedSecrets() {
    val resetRotate = _uiState.value.rotateStep == RotateRecoveryStep.DISPLAY_CODE ||
      _uiState.value.rotateStep == RotateRecoveryStep.VERIFY_GROUPS
    if (resetRotate) {
      clearPendingRotation()
    }
    _uiState.update {
      it.copy(
        testRecoveryInput = "",
        showTestRecoveryInput = false,
        rotatePassphraseInput = "",
        showRotatePassphrase = false,
        rotateStep = if (resetRotate) RotateRecoveryStep.NONE else it.rotateStep,
        newRecoveryGroups = if (resetRotate) emptyList() else it.newRecoveryGroups,
        challengeGroupIndices = if (resetRotate) emptyList() else it.challengeGroupIndices,
        challengeInputs = if (resetRotate) listOf("", "", "") else it.challengeInputs,
      )
    }
  }

  fun clearOnLock() {
    clearEpoch.incrementAndGet()
    backupCancelled.set(true)
    testRestoreCancelled.set(true)
    val uri = activeBackupUri
    val cr = activeContentResolver
    activeBackupUri = null
    activeContentResolver = null
    pendingTestUri = null
    clearPendingRotation()
    _uiState.value = BackupRecoveryUiState()
    if (uri != null && cr != null) {
      cleanupScope.launch {
        deleteDocumentQuietly(cr, uri)
      }
    }
  }

  private fun isStillValid(session: VaultSession, epoch: Int): Boolean =
    session.isActive && clearEpoch.get() == epoch

  private fun clearPendingRotation() {
    pendingRecoveryRotation?.wipe()
    pendingRecoveryRotation = null
  }

  private fun deleteDocumentQuietly(contentResolver: ContentResolver, uri: Uri): Boolean {
    return try {
      DocumentsContract.deleteDocument(contentResolver, uri)
    } catch (_: Exception) {
      false
    }
  }

  override fun onCleared() {
    clearOnLock()
    super.onCleared()
  }
}
