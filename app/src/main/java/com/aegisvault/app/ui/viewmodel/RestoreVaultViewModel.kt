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
)

class RestoreVaultViewModel(
  private val backupManager: VaultBackupManager = VaultBackupManager(),
) : ViewModel() {
  private val _uiState = MutableStateFlow(RestoreVaultUiState())
  val uiState: StateFlow<RestoreVaultUiState> = _uiState.asStateFlow()

  private var selectedBackupUri: Uri? = null

  fun syncVaultExists(exists: Boolean, unfinishedSetup: Boolean = false) {
    _uiState.update { it.copy(vaultAlreadyExists = exists, hasUnfinishedSetup = unfinishedSetup) }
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
    if (repository.vaultExists()) {
      _uiState.update { it.copy(vaultAlreadyExists = true, errorRes = R.string.restore_error_exists) }
      return
    }
    val uri = selectedBackupUri ?: return
    val current = _uiState.value
    if (current.isInspecting) return

    val codeChars = current.recoveryCodeInput.toCharArray()
    _uiState.update { it.copy(isInspecting = true, errorRes = null) }

    viewModelScope.launch {
      try {
        val result = backupManager.inspectBackupAsync(
          inputStreamProvider = { contentResolver.openInputStream(uri) },
          recoveryCodeInput = codeChars,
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
            val errRes = when (result.error) {
              BackupError.WRONG_RECOVERY_CODE -> R.string.restore_error_wrong_code
              BackupError.IO_ERROR -> R.string.backup_test_open_failed
              else -> R.string.restore_error_corrupt
            }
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
    if (repository.vaultExists()) {
      _uiState.update { it.copy(vaultAlreadyExists = true, errorRes = R.string.restore_error_exists) }
      return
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
      )
    }
    onRestoreRunningChanged(true)

    viewModelScope.launch {
      try {
        val result = backupManager.restoreBackupAsync(
          inputStreamProvider = { contentResolver.openInputStream(uri) },
          recoveryCodeInput = codeChars,
          newPassphrase = passChars,
          targetVaultDir = repository.vaultDirForBackup(),
          allowFortressDowngradeToStandard = allowFortressDowngradeToStandard,
          onProgress = { progress ->
            _uiState.update { it.copy(restoreProgress = progress) }
          },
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
              )
            }
          }
          is BackupResult.Failure -> {
            val isFortressError = result.error == BackupError.FORTRESS_HARDWARE_UNAVAILABLE ||
              result.error == BackupError.FORTRESS_HARDWARE_TEMPORARY_ERROR
            if (isFortressError && !allowFortressDowngradeToStandard) {
              _uiState.update { current ->
                current.copy(
                  step = RestoreStep.SET_PASSPHRASE,
                  restoreProgress = null,
                  showFortressDowngradeDialog = true,
                  fortressDialogIsTemporary = result.error == BackupError.FORTRESS_HARDWARE_TEMPORARY_ERROR,
                  errorRes = null,
                )
              }
            } else {
              val errRes = when (result.error) {
                BackupError.VAULT_ALREADY_EXISTS -> R.string.restore_error_exists
                BackupError.WRONG_RECOVERY_CODE -> R.string.restore_error_wrong_code
                BackupError.LOW_STORAGE -> R.string.restore_error_low_storage
                BackupError.INVALID_PASSPHRASE -> R.string.restore_error_passphrase_short
                BackupError.COMMON_PASSPHRASE -> R.string.restore_error_passphrase_common
                BackupError.CORRUPTED_OR_INVALID_BACKUP -> R.string.restore_error_corrupt
                else -> R.string.restore_error_io
              }
              handleRestoreFailure(errRes, vaultExists = result.error == BackupError.VAULT_ALREADY_EXISTS)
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

  private fun handleRestoreFailure(errRes: Int, vaultExists: Boolean) {
    _uiState.update { current ->
      val missingInputs = selectedBackupUri == null || current.recoveryCodeInput.isBlank()
      current.copy(
        step = if (missingInputs) RestoreStep.PICK_FILE else RestoreStep.SET_PASSPHRASE,
        hasSelectedFile = !missingInputs && current.hasSelectedFile,
        restoreProgress = null,
        errorRes = errRes,
        vaultAlreadyExists = vaultExists,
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
      )
    }
  }

  override fun onCleared() {
    clearAll()
    super.onCleared()
  }
}
