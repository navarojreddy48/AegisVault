package com.aegisvault.app.ui.viewmodel

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.vault.BackupError
import com.aegisvault.app.vault.BackupPreview
import com.aegisvault.app.vault.BackupProgress
import com.aegisvault.app.vault.BackupResult
import com.aegisvault.app.vault.PassphraseStrength
import com.aegisvault.app.vault.PassphraseValidationResult
import com.aegisvault.app.vault.PassphraseValidator
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultRegistry
import com.aegisvault.app.vault.VaultRegistrySnapshot
import com.aegisvault.app.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class RestoreStep {
  PICK_FILE,
  ENTER_RECOVERY_CODE,
  REVIEW_BACKUP,
  SET_PASSPHRASE,
  RESTORING,
  SUCCESS,
}

data class RestoreVaultUiState(
  val vaultAlreadyExists: Boolean = false,
  val isSecondVault: Boolean = false,
  val existingStandardVault: Boolean = false,
  val existingFortressVault: Boolean = false,
  val conversionBlockedStandardExists: Boolean = false,
  val step: RestoreStep = RestoreStep.PICK_FILE,
  val hasSelectedFile: Boolean = false,
  val recoveryCodeInput: String = "",
  val showRecoveryCode: Boolean = false,
  val isInspecting: Boolean = false,
  val preview: BackupPreview? = null,
  val newPassphrase: String = "",
  val confirmPassphrase: String = "",
  val showPassphrase: Boolean = false,
  val strength: PassphraseStrength = PassphraseStrength.TOO_SHORT,
  val restoreProgress: BackupProgress? = null,
  val errorRes: Int? = null,
  val hasUnfinishedSetup: Boolean = false,
  val showFortressDowngradeDialog: Boolean = false,
  val fortressDialogIsTemporary: Boolean = false,
  // Not empty: the backup has these damaged files, and [healthyCount] others can still be restored.
  val damagedNames: List<String> = emptyList(),
  val healthyCount: Int = 0,
)

class RestoreVaultViewModel(
  private val backupManager: VaultBackupManager = VaultBackupManager(),
) : ViewModel() {
  private val _uiState = MutableStateFlow(RestoreVaultUiState())
  val uiState: StateFlow<RestoreVaultUiState> = _uiState.asStateFlow()

  private var selectedBackupUri: Uri? = null
  private var lastRestoreAllowedDowngrade = false

  fun syncVaultExists(exists: Boolean, unfinishedSetup: Boolean = false) {
    _uiState.update { it.copy(vaultAlreadyExists = exists, hasUnfinishedSetup = unfinishedSetup) }
  }

  fun syncRegistryState(snapshot: VaultRegistrySnapshot) {
    val noFreeSlot = snapshot.isLoaded && snapshot.freeSlot == null
    _uiState.update {
      it.copy(
        vaultAlreadyExists = noFreeSlot,
        isSecondVault = snapshot.existingVaults.isNotEmpty(),
        existingStandardVault = snapshot.hasStandardVault(),
        existingFortressVault = snapshot.hasFortressVault(),
        hasUnfinishedSetup = snapshot.unfinishedSlots.isNotEmpty(),
      )
    }
  }

  fun onBackupFileSelected(uri: Uri) {
    selectedBackupUri = uri
    _uiState.update {
      it.copy(
        hasSelectedFile = true,
        step = RestoreStep.ENTER_RECOVERY_CODE,
        recoveryCodeInput = "",
        showRecoveryCode = false,
        preview = null,
        errorRes = null,
        conversionBlockedStandardExists = false,
      )
    }
  }

  fun onPickerUnavailable() {
    _uiState.update { it.copy(errorRes = R.string.backup_picker_unavailable) }
  }

  fun updateRecoveryCodeInput(value: String) {
    _uiState.update { it.copy(recoveryCodeInput = value, errorRes = null) }
  }

  fun toggleShowRecoveryCode() {
    _uiState.update { it.copy(showRecoveryCode = !it.showRecoveryCode) }
  }

  fun inspectBackup(contentResolver: ContentResolver, repository: VaultRepository) {
    inspectBackupInternal(contentResolver, singleRepo = repository, registry = null)
  }

  fun inspectBackup(contentResolver: ContentResolver, registry: VaultRegistry) {
    inspectBackupInternal(contentResolver, singleRepo = null, registry = registry)
  }

  private fun inspectBackupInternal(
    contentResolver: ContentResolver,
    singleRepo: VaultRepository?,
    registry: VaultRegistry?,
  ) {
    if (singleRepo != null && singleRepo.vaultExists()) {
      _uiState.update { it.copy(vaultAlreadyExists = true, errorRes = R.string.restore_error_exists) }
      return
    }
    if (registry != null && registry.findFreeSlot() == null) {
      _uiState.update { it.copy(vaultAlreadyExists = true, errorRes = R.string.restore_error_slots_full) }
      return
    }
    val uri = selectedBackupUri ?: return
    val current = _uiState.value
    if (current.isInspecting) return

    val codeChars = current.recoveryCodeInput.toCharArray()
    _uiState.update { it.copy(isInspecting = true, errorRes = null, conversionBlockedStandardExists = false) }

    viewModelScope.launch {
      try {
        val result = backupManager.inspectBackupAsync(
          inputStreamProvider = { contentResolver.openInputStream(uri) },
          recoveryCodeInput = codeChars,
          registry = registry,
        )
        when (result) {
          is BackupResult.Success -> {
            _uiState.update {
              it.copy(
                isInspecting = false,
                preview = result.value,
                step = RestoreStep.REVIEW_BACKUP,
                errorRes = null,
              )
            }
          }
          is BackupResult.Failure -> {
            val errRes = mapBackupErrorToRes(result.error)
            _uiState.update { it.copy(isInspecting = false, errorRes = errRes) }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        _uiState.update { it.copy(isInspecting = false, errorRes = R.string.backup_test_open_failed) }
      } catch (_: OutOfMemoryError) {
        _uiState.update { it.copy(isInspecting = false, errorRes = R.string.backup_test_open_failed) }
      } finally {
        MemoryWipe.zero(codeChars)
      }
    }
  }

  fun proceedToSetPassphrase() {
    _uiState.update { it.copy(step = RestoreStep.SET_PASSPHRASE, errorRes = null) }
  }

  fun backToStep(step: RestoreStep) {
    _uiState.update { it.copy(step = step, errorRes = null) }
  }

  fun updateNewPassphrase(value: String) {
    _uiState.update {
      it.copy(
        newPassphrase = value,
        strength = PassphraseValidator.evaluateStrength(value),
        errorRes = null,
      )
    }
  }

  fun updateConfirmPassphrase(value: String) {
    _uiState.update { it.copy(confirmPassphrase = value, errorRes = null) }
  }

  fun toggleShowPassphrase() {
    _uiState.update { it.copy(showPassphrase = !it.showPassphrase) }
  }

  fun confirmDowngradeAndRestore(
    contentResolver: ContentResolver,
    repository: VaultRepository,
    onRestoreRunningChanged: (Boolean) -> Unit = {},
  ) {
    _uiState.update {
      it.copy(
        showFortressDowngradeDialog = false,
        fortressDialogIsTemporary = false,
      )
    }
    startRestore(
      contentResolver = contentResolver,
      repository = repository,
      allowFortressDowngradeToStandard = true,
      onRestoreRunningChanged = onRestoreRunningChanged,
    )
  }

  fun confirmDowngradeAndRestore(
    contentResolver: ContentResolver,
    registry: VaultRegistry,
    onRestoreRunningChanged: (Boolean) -> Unit = {},
    onSuccess: () -> Unit = {},
  ) {
    if (registry.snapshot().hasStandardVault()) {
      _uiState.update {
        it.copy(
          showFortressDowngradeDialog = false,
          fortressDialogIsTemporary = false,
          conversionBlockedStandardExists = true,
          errorRes = R.string.restore_error_conversion_blocked_standard_exists,
        )
      }
      return
    }
    _uiState.update {
      it.copy(
        showFortressDowngradeDialog = false,
        fortressDialogIsTemporary = false,
      )
    }
    startRestore(
      contentResolver = contentResolver,
      registry = registry,
      allowFortressDowngradeToStandard = true,
      onRestoreRunningChanged = onRestoreRunningChanged,
      onSuccess = onSuccess,
    )
  }

  fun retryFortressRestore(
    contentResolver: ContentResolver,
    repository: VaultRepository,
    onRestoreRunningChanged: (Boolean) -> Unit = {},
  ) {
    _uiState.update {
      it.copy(
        showFortressDowngradeDialog = false,
        fortressDialogIsTemporary = false,
      )
    }
    startRestore(
      contentResolver = contentResolver,
      repository = repository,
      allowFortressDowngradeToStandard = false,
      onRestoreRunningChanged = onRestoreRunningChanged,
    )
  }

  fun retryFortressRestore(
    contentResolver: ContentResolver,
    registry: VaultRegistry,
    onRestoreRunningChanged: (Boolean) -> Unit = {},
    onSuccess: () -> Unit = {},
  ) {
    _uiState.update {
      it.copy(
        showFortressDowngradeDialog = false,
        fortressDialogIsTemporary = false,
      )
    }
    startRestore(
      contentResolver = contentResolver,
      registry = registry,
      allowFortressDowngradeToStandard = false,
      onRestoreRunningChanged = onRestoreRunningChanged,
      onSuccess = onSuccess,
    )
  }

  /** Restores everything except the damaged files that were just listed to the user. */
  fun restoreHealthyItems(
    contentResolver: ContentResolver,
    registry: VaultRegistry,
    onRestoreRunningChanged: (Boolean) -> Unit = {},
    onSuccess: () -> Unit = {},
  ) {
    if (_uiState.value.damagedNames.isEmpty()) return
    dismissDamagedRestore()
    startRestoreInternal(
      contentResolver = contentResolver,
      singleRepo = null,
      registry = registry,
      allowFortressDowngradeToStandard = lastRestoreAllowedDowngrade,
      onRestoreRunningChanged = onRestoreRunningChanged,
      onSuccess = onSuccess,
      skipDamagedItems = true,
    )
  }

  fun dismissDamagedRestore() {
    _uiState.update { it.copy(damagedNames = emptyList(), healthyCount = 0) }
  }

  fun dismissFortressDowngradeDialog() {
    _uiState.update {
      it.copy(
        showFortressDowngradeDialog = false,
        fortressDialogIsTemporary = false,
      )
    }
  }

  fun startRestore(
    contentResolver: ContentResolver,
    repository: VaultRepository,
    allowFortressDowngradeToStandard: Boolean = false,
    onRestoreRunningChanged: (Boolean) -> Unit = {},
  ) {
    startRestoreInternal(
      contentResolver = contentResolver,
      singleRepo = repository,
      registry = null,
      allowFortressDowngradeToStandard = allowFortressDowngradeToStandard,
      onRestoreRunningChanged = onRestoreRunningChanged,
      onSuccess = {},
    )
  }

  fun startRestore(
    contentResolver: ContentResolver,
    registry: VaultRegistry,
    allowFortressDowngradeToStandard: Boolean = false,
    onRestoreRunningChanged: (Boolean) -> Unit = {},
    onSuccess: () -> Unit = {},
  ) {
    startRestoreInternal(
      contentResolver = contentResolver,
      singleRepo = null,
      registry = registry,
      allowFortressDowngradeToStandard = allowFortressDowngradeToStandard,
      onRestoreRunningChanged = onRestoreRunningChanged,
      onSuccess = onSuccess,
    )
  }

  private fun startRestoreInternal(
    contentResolver: ContentResolver,
    singleRepo: VaultRepository?,
    registry: VaultRegistry?,
    allowFortressDowngradeToStandard: Boolean,
    onRestoreRunningChanged: (Boolean) -> Unit,
    onSuccess: () -> Unit,
    skipDamagedItems: Boolean = false,
  ) {
    val targetRepo = when {
      registry != null -> registry.findFreeRepository() ?: run {
        _uiState.update { it.copy(vaultAlreadyExists = true, errorRes = R.string.restore_error_slots_full) }
        return
      }
      singleRepo != null -> {
        if (singleRepo.vaultExists()) {
          _uiState.update { it.copy(vaultAlreadyExists = true, errorRes = R.string.restore_error_exists) }
          return
        }
        singleRepo
      }
      else -> return
    }
    val uri = selectedBackupUri ?: run {
      _uiState.update {
        it.copy(
          step = RestoreStep.PICK_FILE,
          hasSelectedFile = false,
          errorRes = R.string.backup_test_open_failed,
        )
      }
      return
    }
    val state = _uiState.value
    if (state.step == RestoreStep.RESTORING) return

    when (PassphraseValidator.validate(state.newPassphrase)) {
      PassphraseValidationResult.TooShort -> {
        _uiState.update { it.copy(errorRes = R.string.restore_error_passphrase_short) }
        return
      }
      PassphraseValidationResult.CommonPassword -> {
        _uiState.update { it.copy(errorRes = R.string.restore_error_passphrase_common) }
        return
      }
      is PassphraseValidationResult.Valid -> Unit
    }
    if (state.newPassphrase != state.confirmPassphrase) {
      _uiState.update { it.copy(errorRes = R.string.restore_error_passphrase_mismatch) }
      return
    }

    val codeChars = state.recoveryCodeInput.toCharArray()
    val passChars = state.newPassphrase.toCharArray()
    _uiState.update {
      it.copy(
        step = RestoreStep.RESTORING,
        restoreProgress = BackupProgress(0, state.preview?.itemCount ?: 0, isVerifying = true),
        errorRes = null,
        conversionBlockedStandardExists = false,
      )
    }
    lastRestoreAllowedDowngrade = allowFortressDowngradeToStandard
    onRestoreRunningChanged(true)

    viewModelScope.launch {
      try {
        val result = backupManager.restoreBackupAsync(
          inputStreamProvider = { contentResolver.openInputStream(uri) },
          recoveryCodeInput = codeChars,
          newPassphrase = passChars,
          targetVaultDir = targetRepo.vaultDirForBackup(),
          allowFortressDowngradeToStandard = allowFortressDowngradeToStandard,
          registry = registry,
          onProgress = { progress ->
            _uiState.update { it.copy(restoreProgress = progress) }
          },
          skipDamagedItems = skipDamagedItems,
        )
        when (result) {
          is BackupResult.Success -> {
            clearSensitiveInputs()
            _uiState.update {
              it.copy(
                step = RestoreStep.SUCCESS,
                preview = result.value,
                restoreProgress = null,
                errorRes = null,
                showFortressDowngradeDialog = false,
                fortressDialogIsTemporary = false,
                conversionBlockedStandardExists = false,
              )
            }
            onSuccess()
          }
          is BackupResult.Failure -> {
            val isTempError = result.error == BackupError.FORTRESS_HARDWARE_TEMPORARY_ERROR
            val isUnavailable = result.error == BackupError.FORTRESS_HARDWARE_UNAVAILABLE
            val standardAlreadyExists = registry?.snapshot()?.hasStandardVault() == true
            if (result.damagedNames.isNotEmpty() && result.healthyCount > 0) {
              handleRestoreFailure(R.string.restore_error_some_damaged, vaultExists = false)
              // Offered only while the recovery code and passphrase are still filled in.
              _uiState.update {
                if (it.step == RestoreStep.SET_PASSPHRASE) {
                  it.copy(damagedNames = result.damagedNames, healthyCount = result.healthyCount)
                } else {
                  it
                }
              }
            } else if (isTempError) {
              // Temporary Keystore errors must offer Try again (never claim conversion is required).
              _uiState.update { current ->
                current.copy(
                  step = RestoreStep.SET_PASSPHRASE,
                  restoreProgress = null,
                  showFortressDowngradeDialog = true,
                  fortressDialogIsTemporary = true,
                  conversionBlockedStandardExists = false,
                  errorRes = null,
                )
              }
            } else if (isUnavailable && standardAlreadyExists) {
              // Never offer Standard conversion when an Everyday vault is already installed.
              _uiState.update { current ->
                current.copy(
                  step = RestoreStep.SET_PASSPHRASE,
                  restoreProgress = null,
                  showFortressDowngradeDialog = false,
                  fortressDialogIsTemporary = false,
                  conversionBlockedStandardExists = true,
                  errorRes = R.string.restore_error_conversion_blocked_standard_exists,
                )
              }
            } else if (isUnavailable && !allowFortressDowngradeToStandard) {
              _uiState.update { current ->
                current.copy(
                  step = RestoreStep.SET_PASSPHRASE,
                  restoreProgress = null,
                  showFortressDowngradeDialog = true,
                  fortressDialogIsTemporary = false,
                  conversionBlockedStandardExists = false,
                  errorRes = null,
                )
              }
            } else {
              val errRes = mapBackupErrorToRes(result.error)
              handleRestoreFailure(
                errRes = errRes,
                vaultExists = result.error == BackupError.VAULT_ALREADY_EXISTS && registry == null,
                conversionBlocked = result.error == BackupError.CONVERSION_BLOCKED_STANDARD_EXISTS,
              )
            }
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        handleRestoreFailure(R.string.restore_error_io, vaultExists = false)
      } catch (_: OutOfMemoryError) {
        handleRestoreFailure(R.string.restore_error_io, vaultExists = false)
      } finally {
        onRestoreRunningChanged(false)
        MemoryWipe.zero(codeChars)
        MemoryWipe.zero(passChars)
      }
    }
  }

  private fun mapBackupErrorToRes(error: BackupError): Int = when (error) {
    BackupError.VAULT_ALREADY_EXISTS -> R.string.restore_error_exists
    BackupError.VAULT_ID_ALREADY_INSTALLED -> R.string.restore_error_vault_id_exists
    BackupError.VAULT_TYPE_ALREADY_EXISTS -> R.string.restore_error_vault_type_exists_generic
    BackupError.CONVERSION_BLOCKED_STANDARD_EXISTS -> R.string.restore_error_conversion_blocked_standard_exists
    BackupError.WRONG_RECOVERY_CODE -> R.string.restore_error_wrong_code
    BackupError.LOW_STORAGE -> R.string.restore_error_low_storage
    BackupError.INVALID_PASSPHRASE -> R.string.restore_error_passphrase_short
    BackupError.COMMON_PASSPHRASE -> R.string.restore_error_passphrase_common
    BackupError.CORRUPTED_OR_INVALID_BACKUP -> R.string.restore_error_corrupt
    BackupError.NEWER_VERSION -> R.string.backup_error_newer_version
    BackupError.IO_ERROR -> R.string.restore_error_io
    else -> R.string.restore_error_io
  }

  private fun handleRestoreFailure(
    errRes: Int,
    vaultExists: Boolean,
    conversionBlocked: Boolean = false,
  ) {
    _uiState.update { current ->
      val missingInputs = selectedBackupUri == null || current.recoveryCodeInput.isBlank()
      current.copy(
        step = if (missingInputs) RestoreStep.PICK_FILE else RestoreStep.SET_PASSPHRASE,
        hasSelectedFile = !missingInputs && current.hasSelectedFile,
        restoreProgress = null,
        errorRes = errRes,
        vaultAlreadyExists = vaultExists,
        conversionBlockedStandardExists = conversionBlocked,
      )
    }
  }

  fun clearAll() {
    selectedBackupUri = null
    _uiState.value = RestoreVaultUiState()
  }

  fun clearSensitiveInputs() {
    selectedBackupUri = null
    _uiState.update { state ->
      val resetStep = state.step != RestoreStep.RESTORING && state.step != RestoreStep.SUCCESS
      state.copy(
        hasSelectedFile = if (resetStep) false else state.hasSelectedFile,
        step = if (resetStep) RestoreStep.PICK_FILE else state.step,
        recoveryCodeInput = "",
        showRecoveryCode = false,
        newPassphrase = "",
        confirmPassphrase = "",
        showPassphrase = false,
        strength = PassphraseStrength.TOO_SHORT,
        damagedNames = emptyList(),
        healthyCount = 0,
      )
    }
  }

  override fun onCleared() {
    clearAll()
    super.onCleared()
  }
}
