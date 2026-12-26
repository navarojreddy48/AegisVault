package com.aegisvault.app.ui.viewmodel

import android.content.Context
import android.os.CancellationSignal
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.BiometricCipherResult
import com.aegisvault.app.crypto.BiometricKeyManager
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.HardwareLevelCheckResult
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.platform.BiometricAvailability
import com.aegisvault.app.platform.BiometricHelper
import com.aegisvault.app.platform.BiometricPromptOutcome
import com.aegisvault.app.platform.WindowSecurityState
import com.aegisvault.app.ui.model.passphraseCheckErrorRes
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.AutoLockTimeout
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SecuritySettingsUiState(
  val flagSecureApplied: Boolean = true,
  val skippedForDebugEmulator: Boolean = false,
  val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.DEFAULT,
  val isUnlocked: Boolean = false,
  val noteAutosaveEnabled: Boolean = true,
  val biometricAvailability: BiometricAvailability = BiometricAvailability.NO_HARDWARE,
  val biometricEnabled: Boolean = false,
  val biometricHardwareKeyFailed: Boolean = false,
  val showBiometricEnableDialog: Boolean = false,
  val biometricPassphraseInput: String = "",
  val showBiometricPassphrase: Boolean = false,
  val isVerifyingBiometricPassphrase: Boolean = false,
  val biometricDialogErrorRes: Int? = null,
  val biometricStatusRes: Int? = null,
  val biometricStatusIsError: Boolean = false,
  val vaultSecurityMode: SecurityMode = SecurityMode.STANDARD,
  val measuredHardwareLevel: HardwareSecurityLevel = HardwareSecurityLevel.NONE,
  val measuredHardwareCheckFailed: Boolean = false,
  val argon2MemoryKiB: Int? = null,
  val argon2Iterations: Int? = null,
  val argon2Parallelism: Int? = null,
  val lastBackupTestEpochMs: Long? = null,
)

class SecuritySettingsViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(SecuritySettingsUiState())
  val uiState: StateFlow<SecuritySettingsUiState> = _uiState.asStateFlow()

  private var activePromptCancellation: CancellationSignal? = null

  fun updateWindowSecurityState(state: WindowSecurityState) {
    _uiState.update {
      it.copy(
        flagSecureApplied = state.flagSecureApplied,
        skippedForDebugEmulator = state.skippedForDebugEmulator,
      )
    }
  }

  fun updateAutoLockTimeout(timeout: AutoLockTimeout) {
    _uiState.update { it.copy(autoLockTimeout = timeout) }
  }

  fun updateUnlocked(unlocked: Boolean) {
    _uiState.update { it.copy(isUnlocked = unlocked) }
  }

  fun syncPreferencesAndBiometricState(
    context: Context,
    repository: VaultRepository,
    autosaveEnabled: Boolean,
    session: VaultSession? = null,
    backupManager: VaultBackupManager? = null,
  ) {
    val availability = BiometricHelper.checkAvailability(context)
    var mode = session?.securityMode ?: SecurityMode.STANDARD
    var hwLevel = HardwareSecurityLevel.NONE
    var hwCheckFailed = false
    var memKiB: Int? = null
    var iters: Int? = null
    var parallel: Int? = null
    if (repository.vaultExists()) {
      when (val headerRes = repository.readHeaderForInspection()) {
        is VaultOperationResult.Success -> {
          val h = headerRes.value
          mode = h.securityMode
          memKiB = h.argon2Parameters.memoryKiB
          iters = h.argon2Parameters.iterations
          parallel = h.argon2Parameters.parallelism
          if (mode == SecurityMode.HARDWARE_BOUND) {
            when (val check = repository.checkHardwareSecurityLevel(h.vaultId)) {
              is HardwareLevelCheckResult.VerifiedHardware -> hwLevel = check.level
              is HardwareLevelCheckResult.CouldNotCheck -> {
                hwLevel = HardwareSecurityLevel.NONE
                hwCheckFailed = true
              }
              HardwareLevelCheckResult.KeyMissing,
              HardwareLevelCheckResult.ConfirmedSoftware,
              HardwareLevelCheckResult.KeyInvalidated,
              -> hwLevel = HardwareSecurityLevel.NONE
            }
          }
          h.argon2Parameters.wipeSalt()
        }
        is VaultOperationResult.Failure -> Unit
      }
    }
    val enabled = mode == SecurityMode.STANDARD && repository.hasBiometricEnvelope()
    val lastTest = if (session != null && session.isActive && backupManager != null) {
      backupManager.loadLastTestRestoreTimestamp(session, repository.vaultDirForBackup())
    } else {
      null
    }
    _uiState.update {
      it.copy(
        noteAutosaveEnabled = autosaveEnabled,
        biometricAvailability = availability,
        biometricEnabled = enabled,
        vaultSecurityMode = mode,
        measuredHardwareLevel = hwLevel,
        measuredHardwareCheckFailed = hwCheckFailed,
        argon2MemoryKiB = memKiB,
        argon2Iterations = iters,
        argon2Parallelism = parallel,
        lastBackupTestEpochMs = lastTest,
      )
    }
  }

  fun updateNoteAutosaveEnabled(enabled: Boolean) {
    _uiState.update { it.copy(noteAutosaveEnabled = enabled) }
  }

  fun openEnableBiometricDialog() {
    _uiState.update {
      it.copy(
        showBiometricEnableDialog = true,
        biometricPassphraseInput = "",
        showBiometricPassphrase = false,
        isVerifyingBiometricPassphrase = false,
        biometricDialogErrorRes = null,
        biometricStatusRes = null,
        biometricStatusIsError = false,
      )
    }
  }

  fun dismissEnableBiometricDialog() {
    if (_uiState.value.isVerifyingBiometricPassphrase) return
    _uiState.update {
      it.copy(
        showBiometricEnableDialog = false,
        biometricPassphraseInput = "",
        showBiometricPassphrase = false,
        biometricDialogErrorRes = null,
      )
    }
  }

  fun updateBiometricPassphraseInput(value: String) {
    _uiState.update { it.copy(biometricPassphraseInput = value, biometricDialogErrorRes = null) }
  }

  fun toggleShowBiometricPassphrase() {
    _uiState.update { it.copy(showBiometricPassphrase = !it.showBiometricPassphrase) }
  }

  fun submitEnableBiometric(
    context: Context,
    repository: VaultRepository,
    session: VaultSession,
    tracker: UnlockBackoffTracker,
  ) {
    val current = _uiState.value
    if (current.isVerifyingBiometricPassphrase || !session.isActive) return
    if (tracker.isCoolingDown()) {
      _uiState.update {
        it.copy(biometricPassphraseInput = "", biometricDialogErrorRes = R.string.passphrase_wait_error)
      }
      return
    }
    val passChars = current.biometricPassphraseInput.toCharArray()
    _uiState.update { it.copy(isVerifyingBiometricPassphrase = true, biometricDialogErrorRes = null) }

    viewModelScope.launch {
      try {
        val error = repository.checkPassphraseAsync(passChars)
        if (error == VaultError.UNLOCK_FAILED) tracker.recordFailure()
        if (!session.isActive) {
          clearSecrets()
          return@launch
        }
        if (error != null) {
          _uiState.update {
            it.copy(
              isVerifyingBiometricPassphrase = false,
              biometricPassphraseInput = "",
              biometricDialogErrorRes = passphraseCheckErrorRes(error, R.string.settings_biometric_reauth_error),
            )
          }
          return@launch
        }

        val headerRes = withContext(Dispatchers.IO) { repository.readHeaderForInspection() }
        val header = when (headerRes) {
          is VaultOperationResult.Success -> headerRes.value
          is VaultOperationResult.Failure -> {
            _uiState.update {
              it.copy(
                isVerifyingBiometricPassphrase = false,
                showBiometricEnableDialog = false,
                biometricPassphraseInput = "",
                biometricStatusRes = R.string.settings_biometric_enable_failed,
                biometricStatusIsError = true,
              )
            }
            return@launch
          }
        }
        if (header.securityMode != SecurityMode.STANDARD) {
          header.argon2Parameters.wipeSalt()
          _uiState.update {
            it.copy(
              isVerifyingBiometricPassphrase = false,
              showBiometricEnableDialog = false,
              biometricPassphraseInput = "",
              biometricEnabled = false,
              vaultSecurityMode = header.securityMode,
              biometricStatusRes = R.string.settings_biometric_unavailable_fortress,
              biometricStatusIsError = true,
            )
          }
          return@launch
        }

        val vaultId = header.vaultId.copyOf()
        header.argon2Parameters.wipeSalt()

        val cipherRes = withContext(Dispatchers.Default) {
          BiometricKeyManager.createEncryptCipherForEnrollment(vaultId)
        }
        if (!session.isActive) {
          BiometricKeyManager.deleteKey(vaultId)
          clearSecrets()
          return@launch
        }
        when (cipherRes) {
          is BiometricCipherResult.Ready -> {
            _uiState.update {
              it.copy(
                isVerifyingBiometricPassphrase = false,
                showBiometricEnableDialog = false,
                biometricPassphraseInput = "",
                showBiometricPassphrase = false,
                biometricHardwareKeyFailed = false,
              )
            }
            cancelActivePrompt()
            activePromptCancellation = BiometricHelper.authenticateWithCryptoObject(
              context = context,
              title = context.getString(R.string.biometric_prompt_enroll_title),
              subtitle = context.getString(R.string.biometric_prompt_enroll_subtitle),
              cipher = cipherRes.cipher,
            ) { outcome ->
              activePromptCancellation = null
              when (outcome) {
                is BiometricPromptOutcome.Authenticated -> {
                  if (!session.isActive) {
                    BiometricKeyManager.deleteKey(vaultId)
                    return@authenticateWithCryptoObject
                  }
                  viewModelScope.launch {
                    val savedOk = withContext(Dispatchers.IO) {
                      val envRes = try {
                        session.useVmk { vmk ->
                          BiometricKeyManager.encryptVmkWithCipher(outcome.cipher, vmk, vaultId)
                        }
                      } catch (_: Exception) {
                        CryptoResult.Failure(com.aegisvault.app.crypto.CryptoErrorReason.CRYPTO_FAILURE)
                      }
                      when (envRes) {
                        is CryptoResult.Success -> {
                          repository.saveBiometricEnvelope(envRes.value) is VaultOperationResult.Success
                        }
                        is CryptoResult.Failure -> false
                      }
                    }
                    if (!savedOk) {
                      repository.deleteBiometricEnrollment(vaultId)
                      _uiState.update {
                        it.copy(
                          biometricEnabled = false,
                          biometricStatusRes = R.string.settings_biometric_enable_failed,
                          biometricStatusIsError = true,
                        )
                      }
                    } else {
                      _uiState.update {
                        it.copy(
                          biometricEnabled = true,
                          biometricStatusRes = R.string.settings_biometric_enabled_success,
                          biometricStatusIsError = false,
                        )
                      }
                    }
                  }
                }
                BiometricPromptOutcome.Cancelled -> {
                  BiometricKeyManager.deleteKey(vaultId)
                }
                BiometricPromptOutcome.Lockout,
                BiometricPromptOutcome.Error,
                -> {
                  BiometricKeyManager.deleteKey(vaultId)
                  _uiState.update {
                    it.copy(
                      biometricEnabled = false,
                      biometricStatusRes = R.string.settings_biometric_enable_failed,
                      biometricStatusIsError = true,
                    )
                  }
                }
              }
            }
          }
          BiometricCipherResult.HardwareUnavailable -> {
            _uiState.update {
              it.copy(
                isVerifyingBiometricPassphrase = false,
                showBiometricEnableDialog = false,
                biometricPassphraseInput = "",
                biometricHardwareKeyFailed = true,
                biometricStatusRes = R.string.settings_biometric_unavailable_keystore,
                biometricStatusIsError = true,
              )
            }
          }
          else -> {
            BiometricKeyManager.deleteKey(vaultId)
            _uiState.update {
              it.copy(
                isVerifyingBiometricPassphrase = false,
                showBiometricEnableDialog = false,
                biometricPassphraseInput = "",
                biometricStatusRes = R.string.settings_biometric_enable_failed,
                biometricStatusIsError = true,
              )
            }
          }
        }
      } finally {
        MemoryWipe.zero(passChars)
      }
    }
  }

  fun disableBiometric(repository: VaultRepository) {
    cancelActivePrompt()
    viewModelScope.launch {
      withContext(Dispatchers.IO) {
        repository.deleteBiometricEnrollment()
      }
      _uiState.update {
        it.copy(
          biometricEnabled = false,
          biometricStatusRes = R.string.settings_biometric_disabled_success,
          biometricStatusIsError = false,
        )
      }
    }
  }

  fun clearSecrets() {
    cancelActivePrompt()
    _uiState.update {
      it.copy(
        biometricPassphraseInput = "",
        showBiometricPassphrase = false,
        showBiometricEnableDialog = false,
        isVerifyingBiometricPassphrase = false,
        biometricDialogErrorRes = null,
      )
    }
  }

  fun cancelActivePrompt() {
    try {
      activePromptCancellation?.cancel()
    } catch (_: Exception) {
      // Ignore cancellation errors.
    }
    activePromptCancellation = null
  }

  override fun onCleared() {
    clearSecrets()
    super.onCleared()
  }
}
