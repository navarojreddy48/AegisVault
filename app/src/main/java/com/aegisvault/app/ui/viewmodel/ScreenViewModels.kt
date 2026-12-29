package com.aegisvault.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Context
import android.os.CancellationSignal
import com.aegisvault.app.R
import com.aegisvault.app.crypto.BiometricCipherResult
import com.aegisvault.app.crypto.BiometricKeyManager
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.platform.BiometricAvailability
import com.aegisvault.app.platform.BiometricHelper
import com.aegisvault.app.platform.BiometricPromptOutcome
import com.aegisvault.app.vault.PassphraseStrength
import com.aegisvault.app.vault.PassphraseValidationResult
import com.aegisvault.app.vault.PassphraseValidator
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRegistry
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class CreateVaultStep {
  ENTER_PASSPHRASE,
  SHOW_RECOVERY_CODE,
  VERIFY_RECOVERY_CODE,
}

data class CreateVaultUiState(
  val step: CreateVaultStep = CreateVaultStep.ENTER_PASSPHRASE,
  val selectedMode: SecurityMode = SecurityMode.STANDARD,
  val allowedModes: List<SecurityMode> = listOf(SecurityMode.STANDARD, SecurityMode.HARDWARE_BOUND),
  val isAddingSecondVault: Boolean = false,
  val passphrase: String = "",
  val confirmPassphrase: String = "",
  val showPassphrase: Boolean = false,
  val strength: PassphraseStrength = PassphraseStrength.TOO_SHORT,
  val isWorking: Boolean = false,
  val isCommitting: Boolean = false,
  val errorType: CreateVaultError? = null,
  val recoveryGroups: List<String> = emptyList(),
  val challengeGroupIndices: List<Int> = emptyList(), // 0-based indices into 9 groups
  val challengeInputs: List<String> = listOf("", "", ""),
)

enum class CreateVaultError {
  TOO_SHORT,
  COMMON_PASSWORD,
  MISMATCH,
  CREATE_FAILED,
  RECOVERY_VERIFY_MISMATCH,
  VAULT_ALREADY_EXISTS,
  VAULT_TYPE_ALREADY_EXISTS,
  INTERRUPTED_RESTART,
  CREATED_LOCKED_AFTER_BACKGROUND,
  FORTRESS_UNAVAILABLE,
  FORTRESS_TEMPORARY_ERROR,
}

class CreateVaultViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(CreateVaultUiState())
  val uiState: StateFlow<CreateVaultUiState> = _uiState.asStateFlow()

  private var preparedVault: VaultRepository.PreparedVault? = null
  private var recoveryCodeChars: CharArray? = null
  private var createAttemptEpoch: Long? = null
  private var sessionManagerRef: com.aegisvault.app.vault.VaultSessionManager? = null
  @Volatile
  private var isCommitting: Boolean = false
  @Volatile
  private var interruptedDuringCommit: Boolean = false

  fun configureForAllowedModes(
    allowedModes: List<SecurityMode>,
    isSecondVault: Boolean,
  ) {
    val current = _uiState.value
    if (current.isWorking || current.isCommitting || preparedVault != null) return
    val sanitized = allowedModes.filter { it == SecurityMode.STANDARD || it == SecurityMode.HARDWARE_BOUND }.distinct()
    val nextMode = when {
      current.selectedMode in sanitized -> current.selectedMode
      sanitized.isNotEmpty() -> sanitized.first()
      else -> SecurityMode.HARDWARE_BOUND
    }
    _uiState.update {
      it.copy(
        allowedModes = sanitized,
        isAddingSecondVault = isSecondVault,
        selectedMode = nextMode,
        errorType = if (sanitized.isEmpty()) CreateVaultError.VAULT_ALREADY_EXISTS else null,
      )
    }
  }

  fun selectSecurityMode(mode: SecurityMode) {
    if (mode == SecurityMode.PASSPHRASE_ONLY) return
    val current = _uiState.value
    if (current.isWorking || current.step != CreateVaultStep.ENTER_PASSPHRASE) return
    if (mode !in current.allowedModes) return
    _uiState.update { it.copy(selectedMode = mode, errorType = null) }
  }

  fun switchToStandardMode() {
    val current = _uiState.value
    if (current.isWorking || current.step != CreateVaultStep.ENTER_PASSPHRASE) return
    if (SecurityMode.STANDARD !in current.allowedModes) {
      _uiState.update { it.copy(errorType = CreateVaultError.VAULT_TYPE_ALREADY_EXISTS) }
      return
    }
    _uiState.update { it.copy(selectedMode = SecurityMode.STANDARD, errorType = null) }
  }

  fun updatePassphrase(value: String) {
    _uiState.update {
      it.copy(
        passphrase = value,
        strength = PassphraseValidator.evaluateStrength(value),
        errorType = null,
      )
    }
  }

  fun updateConfirmPassphrase(value: String) {
    _uiState.update {
      it.copy(
        confirmPassphrase = value,
        errorType = null,
      )
    }
  }

  fun toggleShowPassphrase() {
    _uiState.update { it.copy(showPassphrase = !it.showPassphrase) }
  }

  fun createVault(
    repository: VaultRepository,
    sessionManager: com.aegisvault.app.vault.VaultSessionManager? = null,
  ) {
    val state = _uiState.value
    if (state.isWorking) return
    if (state.selectedMode !in state.allowedModes) {
      _uiState.update {
        it.copy(
          errorType = if (state.allowedModes.isEmpty()) {
            CreateVaultError.VAULT_ALREADY_EXISTS
          } else {
            CreateVaultError.VAULT_TYPE_ALREADY_EXISTS
          },
        )
      }
      return
    }

    when (PassphraseValidator.validate(state.passphrase)) {
      PassphraseValidationResult.TooShort -> {
        _uiState.update { it.copy(errorType = CreateVaultError.TOO_SHORT) }
        return
      }
      PassphraseValidationResult.CommonPassword -> {
        _uiState.update { it.copy(errorType = CreateVaultError.COMMON_PASSWORD) }
        return
      }
      is PassphraseValidationResult.Valid -> Unit
    }

    if (state.passphrase != state.confirmPassphrase) {
      _uiState.update { it.copy(errorType = CreateVaultError.MISMATCH) }
      return
    }

    sessionManagerRef = sessionManager
    val attemptEpoch = sessionManager?.beginUnlockAttempt()
    createAttemptEpoch = attemptEpoch
    if (attemptEpoch != null && attemptEpoch < 0L) {
      onSetupInterrupted()
      return
    }

    val passChars = state.passphrase.toCharArray()
    val chosenMode = state.selectedMode
    val preservedAllowed = state.allowedModes
    val preservedSecond = state.isAddingSecondVault
    _uiState.update { it.copy(isWorking = true, errorType = null) }

    viewModelScope.launch {
      try {
        when (val result = repository.prepareVaultAsync(passChars, chosenMode)) {
          is VaultOperationResult.Success -> {
            val prepared = result.value
            if (sessionManager != null && attemptEpoch != null && sessionManager.beginUnlockAttempt() != attemptEpoch) {
              prepared.wipe(lockSession = true)
              onSetupInterrupted()
              return@launch
            }
            preparedVault?.wipe(lockSession = true)
            preparedVault = prepared
            MemoryWipe.zero(recoveryCodeChars)
            recoveryCodeChars = prepared.recoveryCodeChars.copyOf()
            val groups = repository.formatRecoveryGroups(prepared.recoveryCodeChars)
            val chosen = (0 until groups.size).shuffled().take(3).sorted()
            sessionManager?.beginPendingCreation()
            _uiState.value = CreateVaultUiState(
              step = CreateVaultStep.SHOW_RECOVERY_CODE,
              selectedMode = chosenMode,
              allowedModes = preservedAllowed,
              isAddingSecondVault = preservedSecond,
              recoveryGroups = groups,
              challengeGroupIndices = chosen,
              challengeInputs = listOf("", "", ""),
            )
          }
          is VaultOperationResult.Failure -> {
            val err = when (result.error) {
              VaultError.INVALID_PASSPHRASE -> CreateVaultError.TOO_SHORT
              VaultError.COMMON_PASSPHRASE -> CreateVaultError.COMMON_PASSWORD
              VaultError.VAULT_ALREADY_EXISTS -> CreateVaultError.VAULT_ALREADY_EXISTS
              VaultError.VAULT_TYPE_ALREADY_EXISTS -> CreateVaultError.VAULT_TYPE_ALREADY_EXISTS
              VaultError.FORTRESS_HARDWARE_UNAVAILABLE -> CreateVaultError.FORTRESS_UNAVAILABLE
              VaultError.HARDWARE_KEY_TEMPORARY_ERROR -> CreateVaultError.FORTRESS_TEMPORARY_ERROR
              else -> CreateVaultError.CREATE_FAILED
            }
            _uiState.update { it.copy(isWorking = false, errorType = err) }
          }
        }
      } finally {
        MemoryWipe.zero(passChars)
      }
    }
  }

  fun proceedToVerification() {
    _uiState.update { it.copy(step = CreateVaultStep.VERIFY_RECOVERY_CODE, errorType = null) }
  }

  fun returnToRecoveryDisplay() {
    _uiState.update { it.copy(step = CreateVaultStep.SHOW_RECOVERY_CODE, errorType = null) }
  }

  fun updateChallengeInput(position: Int, value: String) {
    _uiState.update { state ->
      val updated = state.challengeInputs.toMutableList()
      if (position in updated.indices) {
        updated[position] = value
      }
      state.copy(challengeInputs = updated, errorType = null)
    }
  }

  fun verifyRecoveryAndFinish(
    repository: VaultRepository,
    sessionManager: com.aegisvault.app.vault.VaultSessionManager? = null,
    onCompleted: (VaultSession) -> Unit,
  ) {
    val state = _uiState.value
    if (state.isWorking) return
    val expectedGroups = state.recoveryGroups
    val indices = state.challengeGroupIndices
    val inputs = state.challengeInputs
    val prepared = preparedVault ?: return

    if (indices.size != 3 || inputs.size != 3) {
      _uiState.update { it.copy(errorType = CreateVaultError.RECOVERY_VERIFY_MISMATCH) }
      return
    }

    val allMatch = indices.indices.all { i ->
      val rawInput = inputs[i].toCharArray()
      val normalized = try {
        repository.normalizeRecoveryGroup(rawInput)
      } finally {
        MemoryWipe.zero(rawInput)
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
      _uiState.update { it.copy(errorType = CreateVaultError.RECOVERY_VERIFY_MISMATCH) }
      return
    }

    val manager = sessionManager ?: sessionManagerRef
    val epoch = createAttemptEpoch
    if (manager != null && epoch != null && manager.beginUnlockAttempt() != epoch) {
      onSetupInterrupted()
      return
    }

    isCommitting = true
    interruptedDuringCommit = false
    _uiState.update { it.copy(isWorking = true, isCommitting = true, errorType = null) }
    viewModelScope.launch {
      val commitResult = try {
        withContext(NonCancellable) {
          repository.commitPreparedVaultAsync(prepared)
        }
      } finally {
        isCommitting = false
      }
      val wasInterrupted = interruptedDuringCommit
      interruptedDuringCommit = false
      when (commitResult) {
        is VaultOperationResult.Success -> {
          val session = commitResult.value
          if (wasInterrupted) {
            // Vault was fully written and verified; keep it, lock the session, and tell user to unlock.
            session.lock()
            prepared.wipe(lockSession = true)
            preparedVault = null
            clearSensitiveState(lockPendingSession = false)
            _uiState.value = CreateVaultUiState(errorType = CreateVaultError.CREATED_LOCKED_AFTER_BACKGROUND)
            return@launch
          }
          if (manager != null) {
            val started = manager.startSession(
              session = session,
              requireNewPassphrase = false,
              attemptEpoch = epoch,
              repository = repository,
            )
            if (!started) {
              // Vault was written to disk and startSession already locked the session.
              prepared.wipe(lockSession = true)
              preparedVault = null
              MemoryWipe.zero(recoveryCodeChars)
              recoveryCodeChars = null
              createAttemptEpoch = null
              _uiState.value = CreateVaultUiState(errorType = CreateVaultError.CREATED_LOCKED_AFTER_BACKGROUND)
              return@launch
            }
          }
          prepared.wipe(lockSession = false)
          preparedVault = null
          clearSensitiveState(lockPendingSession = false)
          onCompleted(session)
        }
        is VaultOperationResult.Failure -> {
          val err = when {
            wasInterrupted -> CreateVaultError.INTERRUPTED_RESTART
            commitResult.error == VaultError.VAULT_ALREADY_EXISTS -> CreateVaultError.VAULT_ALREADY_EXISTS
            commitResult.error == VaultError.VAULT_TYPE_ALREADY_EXISTS -> CreateVaultError.VAULT_TYPE_ALREADY_EXISTS
            else -> CreateVaultError.CREATE_FAILED
          }
          clearSensitiveState(lockPendingSession = true)
          _uiState.update { it.copy(isWorking = false, isCommitting = false, errorType = err) }
        }
      }
    }
  }

  /**
   * Called when the app leaves the foreground, screen turns off, or inactivity timeout fires
   * while vault creation is active. If a commit is currently writing to disk, defers the wipe
   * (with session lock enabled) without blocking the main thread so the header is never damaged
   * and no session is ever left unlocked if nobody takes it over.
   */
  fun onSetupInterrupted() {
    sessionManagerRef?.endPendingCreation()
    if (isCommitting) {
      interruptedDuringCommit = true
      preparedVault?.wipe(lockSession = true)
      MemoryWipe.zero(recoveryCodeChars)
      recoveryCodeChars = null
      createAttemptEpoch = null
      return
    }
    preparedVault?.wipe(lockSession = true)
    preparedVault = null
    MemoryWipe.zero(recoveryCodeChars)
    recoveryCodeChars = null
    createAttemptEpoch = null
    val current = _uiState.value
    _uiState.value = CreateVaultUiState(
      selectedMode = current.allowedModes.firstOrNull() ?: current.selectedMode,
      allowedModes = current.allowedModes,
      isAddingSecondVault = current.isAddingSecondVault,
      errorType = CreateVaultError.INTERRUPTED_RESTART,
    )
  }

  /**
   * Clears typed passphrases when backgrounded during ENTER_PASSPHRASE, or interrupts and wipes
   * the full pending vault if the recovery code had already been generated.
   */
  fun onAppBackgrounded() {
    if (preparedVault != null || _uiState.value.step != CreateVaultStep.ENTER_PASSPHRASE) {
      onSetupInterrupted()
    } else {
      _uiState.update {
        it.copy(
          passphrase = "",
          confirmPassphrase = "",
          showPassphrase = false,
          strength = PassphraseStrength.TOO_SHORT,
        )
      }
    }
  }

  fun clearSensitiveState(lockPendingSession: Boolean = true) {
    sessionManagerRef?.endPendingCreation()
    if (lockPendingSession) {
      if (isCommitting) {
        interruptedDuringCommit = true
      }
      preparedVault?.wipe(lockSession = true)
      if (!isCommitting) {
        preparedVault = null
      }
    }
    createAttemptEpoch = null
    MemoryWipe.zero(recoveryCodeChars)
    recoveryCodeChars = null
    _uiState.value = CreateVaultUiState()
  }

  override fun onCleared() {
    if (isCommitting) {
      interruptedDuringCommit = true
    }
    clearSensitiveState(lockPendingSession = true)
    super.onCleared()
  }
}

enum class UnlockMode {
  PASSPHRASE,
  RECOVERY_CODE,
}

enum class UnlockErrorType {
  GENERIC,
  CORRUPTED,
  NEWER_VERSION,
  VAULT_MISSING,
  HARDWARE_KEY_MISSING,
  HARDWARE_KEY_TEMPORARY_ERROR,
  HARDWARE_KEY_MISMATCH,
}

data class UnlockUiState(
  val mode: UnlockMode = UnlockMode.PASSPHRASE,
  val vaultSecurityMode: SecurityMode = SecurityMode.STANDARD,
  val vaultSlotId: String? = null,
  val vaultDamaged: Boolean = false,
  val input: String = "",
  val showInput: Boolean = false,
  val isWorking: Boolean = false,
  val errorType: UnlockErrorType? = null,
  val cooldownSeconds: Int = 0,
  val vaultExists: Boolean = true,
  val canUseBiometric: Boolean = false,
  val passphraseReminderDue: Boolean = false,
  val biometricNoticeRes: Int? = null,
  val biometricNoticeIsError: Boolean = false,
  val exportLockedWhilePickerOpen: Boolean = false,
)

class UnlockViewModel : ViewModel() {
  private var backoffTracker = UnlockBackoffTracker { System.nanoTime() / 1_000_000L }
  private var boundSlotId: String? = null
  private var cooldownJob: Job? = null
  private var activePromptCancellation: CancellationSignal? = null
  private var autoPromptAttemptedForSlot: String? = null

  private val _uiState = MutableStateFlow(UnlockUiState())
  val uiState: StateFlow<UnlockUiState> = _uiState.asStateFlow()

  fun bindToVault(slotId: String?, tracker: UnlockBackoffTracker) {
    val slotChanged = boundSlotId != slotId
    boundSlotId = slotId
    backoffTracker = tracker
    val remaining = tracker.remainingDelayMs()
    val seconds = if (remaining > 0L) ((remaining + 999L) / 1000L).toInt() else 0
    if (slotChanged) {
      cancelBiometricPrompt()
      cooldownJob?.cancel()
      autoPromptAttemptedForSlot = null
      _uiState.update {
        it.copy(
          vaultSlotId = slotId,
          vaultDamaged = false,
          mode = UnlockMode.PASSPHRASE,
          input = "",
          showInput = false,
          isWorking = false,
          errorType = null,
          cooldownSeconds = seconds,
          canUseBiometric = false,
          passphraseReminderDue = false,
          biometricNoticeRes = null,
          biometricNoticeIsError = false,
        )
      }
    } else {
      _uiState.update { it.copy(vaultSlotId = slotId, cooldownSeconds = seconds) }
    }
    if (remaining > 0L) {
      startCooldownTicker()
    }
  }

  fun syncVaultExists(exists: Boolean) {
    _uiState.update { it.copy(vaultExists = exists) }
  }

  fun showExportLockedNotice() {
    _uiState.update { it.copy(exportLockedWhilePickerOpen = true) }
  }

  fun dismissExportLockedNotice() {
    _uiState.update { it.copy(exportLockedWhilePickerOpen = false) }
  }

  fun syncBiometricAvailability(context: Context, repository: VaultRepository) {
    val targetSlot = repository.slotId
    val exists = repository.vaultExists()
    var damaged = false
    val headerMode = if (exists) {
      when (val h = repository.readHeaderForInspection()) {
        is VaultOperationResult.Success -> {
          val mode = h.value.securityMode
          h.value.argon2Parameters.wipeSalt()
          if (mode != SecurityMode.STANDARD && mode != SecurityMode.HARDWARE_BOUND) {
            damaged = true
          }
          mode
        }
        is VaultOperationResult.Failure -> {
          damaged = true
          SecurityMode.STANDARD
        }
      }
    } else {
      SecurityMode.STANDARD
    }
    if (boundSlotId != null && boundSlotId != targetSlot) return
    val isStandard = !damaged && headerMode == SecurityMode.STANDARD
    val hasEnv = exists && isStandard && repository.hasBiometricEnvelope()
    val avail = if (hasEnv) BiometricHelper.checkAvailability(context) else BiometricAvailability.NO_HARDWARE
    val reminderDue = hasEnv && repository.isPassphraseReminderDue()
    val canUse = hasEnv && avail == BiometricAvailability.AVAILABLE && !reminderDue
    val remaining = backoffTracker.remainingDelayMs()
    val seconds = if (remaining > 0L) ((remaining + 999L) / 1000L).toInt() else 0
    _uiState.update {
      it.copy(
        vaultExists = exists,
        vaultSlotId = targetSlot,
        vaultSecurityMode = headerMode,
        vaultDamaged = damaged,
        canUseBiometric = canUse,
        cooldownSeconds = seconds,
        errorType = if (damaged) UnlockErrorType.CORRUPTED else it.errorType,
        passphraseReminderDue = reminderDue && avail == BiometricAvailability.AVAILABLE,
        biometricNoticeRes = if (reminderDue && avail == BiometricAvailability.AVAILABLE) {
          R.string.unlock_passphrase_reminder
        } else {
          it.biometricNoticeRes
        },
        biometricNoticeIsError = if (reminderDue && avail == BiometricAvailability.AVAILABLE) {
          false
        } else {
          it.biometricNoticeIsError
        },
      )
    }
    if (remaining > 0L) {
      startCooldownTicker()
    }
  }

  fun shouldAutoPromptBiometric(wasManualLock: Boolean, slotId: String? = boundSlotId): Boolean {
    val key = slotId ?: "default"
    if (wasManualLock) {
      autoPromptAttemptedForSlot = key
      return false
    }
    if (autoPromptAttemptedForSlot == key) return false
    val state = _uiState.value
    if (state.vaultDamaged || state.vaultSecurityMode != SecurityMode.STANDARD) return false
    if (!state.canUseBiometric || state.passphraseReminderDue || state.isWorking) return false
    autoPromptAttemptedForSlot = key
    return true
  }

  fun startBiometricUnlock(
    context: Context,
    repository: VaultRepository,
    sessionManager: com.aegisvault.app.vault.VaultSessionManager,
    onUnlocked: (VaultSession) -> Unit,
  ) {
    val state = _uiState.value
    if (state.isWorking || !state.canUseBiometric || state.vaultDamaged || state.vaultSecurityMode != SecurityMode.STANDARD) return
    val attemptEpoch = sessionManager.beginUnlockAttempt()
    if (attemptEpoch < 0L) return
    val callSlotId = repository.slotId
    val callTracker = backoffTracker

    viewModelScope.launch {
      val headerRes = withContext(Dispatchers.IO) { repository.readHeaderForInspection() }
      if (boundSlotId != null && boundSlotId != callSlotId) {
        if (headerRes is VaultOperationResult.Success) headerRes.value.argon2Parameters.wipeSalt()
        return@launch
      }
      val header = when (headerRes) {
        is VaultOperationResult.Success -> headerRes.value
        is VaultOperationResult.Failure -> {
          _uiState.update {
            it.copy(
              canUseBiometric = false,
              vaultDamaged = true,
              biometricNoticeRes = R.string.unlock_biometric_error,
              biometricNoticeIsError = true,
            )
          }
          return@launch
        }
      }
      if (header.securityMode != SecurityMode.STANDARD) {
        header.argon2Parameters.wipeSalt()
        _uiState.update { it.copy(canUseBiometric = false) }
        return@launch
      }

      val envRes = withContext(Dispatchers.IO) { repository.readBiometricEnvelope(header.vaultId) }
      if (boundSlotId != null && boundSlotId != callSlotId) {
        header.argon2Parameters.wipeSalt()
        return@launch
      }
      val envelope = when (envRes) {
        is VaultOperationResult.Success -> envRes.value
        is VaultOperationResult.Failure -> {
          header.argon2Parameters.wipeSalt()
          _uiState.update {
            it.copy(
              canUseBiometric = false,
              biometricNoticeRes = R.string.unlock_biometric_corrupted,
              biometricNoticeIsError = true,
            )
          }
          return@launch
        }
      }

      val cipherRes = withContext(Dispatchers.Default) {
        BiometricKeyManager.createDecryptCipher(header.vaultId, envelope)
      }
      if (boundSlotId != null && boundSlotId != callSlotId) {
        header.argon2Parameters.wipeSalt()
        return@launch
      }
      when (cipherRes) {
        is BiometricCipherResult.Ready -> {
          cancelBiometricPrompt()
          if (sessionManager.beginUnlockAttempt() != attemptEpoch) {
            header.argon2Parameters.wipeSalt()
            return@launch
          }
          activePromptCancellation = BiometricHelper.authenticateWithCryptoObject(
            context = context,
            title = context.getString(R.string.biometric_prompt_unlock_title_everyday),
            subtitle = context.getString(R.string.biometric_prompt_unlock_subtitle),
            cipher = cipherRes.cipher,
          ) { outcome ->
            activePromptCancellation = null
            if (boundSlotId != null && boundSlotId != callSlotId) {
              header.argon2Parameters.wipeSalt()
              return@authenticateWithCryptoObject
            }
            when (outcome) {
              is BiometricPromptOutcome.Authenticated -> {
                _uiState.update { it.copy(isWorking = true, errorType = null, biometricNoticeRes = null) }
                viewModelScope.launch {
                  val vmkRes = withContext(Dispatchers.Default) {
                    BiometricKeyManager.decryptVmkWithCipher(outcome.cipher, envelope, header.vaultId)
                  }
                  val decryptedVmk = when (vmkRes) {
                    is CryptoResult.Success -> vmkRes.value
                    is CryptoResult.Failure -> {
                      header.argon2Parameters.wipeSalt()
                      if (boundSlotId == null || boundSlotId == callSlotId) {
                        _uiState.update {
                          it.copy(
                            isWorking = false,
                            biometricNoticeRes = R.string.unlock_biometric_error,
                            biometricNoticeIsError = true,
                          )
                        }
                      }
                      return@launch
                    }
                  }
                  when (val unlockRes = repository.unlockWithDecryptedVmkAsync(header, decryptedVmk)) {
                    is VaultOperationResult.Success -> {
                      if (boundSlotId != null && boundSlotId != callSlotId) {
                        unlockRes.value.lock()
                        return@launch
                      }
                      val started = sessionManager.startSession(
                        session = unlockRes.value,
                        requireNewPassphrase = false,
                        attemptEpoch = attemptEpoch,
                        repository = repository,
                      )
                      if (!started) {
                        _uiState.update { it.copy(isWorking = false) }
                        return@launch
                      }
                      callTracker.reset()
                      cooldownJob?.cancel()
                      _uiState.update {
                        it.copy(
                          input = "",
                          showInput = false,
                          isWorking = false,
                          errorType = null,
                          cooldownSeconds = 0,
                          biometricNoticeRes = null,
                        )
                      }
                      onUnlocked(unlockRes.value)
                    }
                    is VaultOperationResult.Failure -> {
                      if (boundSlotId == null || boundSlotId == callSlotId) {
                        _uiState.update {
                          it.copy(
                            isWorking = false,
                            errorType = if (unlockRes.error == VaultError.NEWER_VERSION) {
                              UnlockErrorType.NEWER_VERSION
                            } else {
                              UnlockErrorType.CORRUPTED
                            },
                          )
                        }
                      }
                    }
                  }
                }
              }
              BiometricPromptOutcome.Cancelled -> {
                header.argon2Parameters.wipeSalt()
              }
              BiometricPromptOutcome.Lockout -> {
                header.argon2Parameters.wipeSalt()
                _uiState.update {
                  it.copy(
                    biometricNoticeRes = R.string.unlock_biometric_lockout,
                    biometricNoticeIsError = true,
                  )
                }
              }
              BiometricPromptOutcome.Error -> {
                header.argon2Parameters.wipeSalt()
                _uiState.update {
                  it.copy(
                    biometricNoticeRes = R.string.unlock_biometric_error,
                    biometricNoticeIsError = true,
                  )
                }
              }
            }
          }
        }
        BiometricCipherResult.KeyInvalidated,
        BiometricCipherResult.KeyMissing,
        -> {
          val vaultIdCopy = header.vaultId.copyOf()
          header.argon2Parameters.wipeSalt()
          withContext(Dispatchers.IO) {
            repository.deleteBiometricEnrollment(vaultIdCopy)
          }
          _uiState.update {
            it.copy(
              canUseBiometric = false,
              biometricNoticeRes = R.string.unlock_biometric_invalidated,
              biometricNoticeIsError = true,
            )
          }
        }
        BiometricCipherResult.HardwareUnavailable,
        BiometricCipherResult.Failed,
        -> {
          header.argon2Parameters.wipeSalt()
          _uiState.update {
            it.copy(
              canUseBiometric = false,
              biometricNoticeRes = R.string.unlock_biometric_error,
              biometricNoticeIsError = true,
            )
          }
        }
      }
    }
  }

  fun cancelBiometricPrompt() {
    try {
      activePromptCancellation?.cancel()
    } catch (_: Exception) {
      // Ignore cancellation errors.
    }
    activePromptCancellation = null
  }

  fun updateInput(value: String) {
    _uiState.update { it.copy(input = value, errorType = null) }
  }

  fun toggleShowInput() {
    _uiState.update { it.copy(showInput = !it.showInput) }
  }

  fun switchMode(mode: UnlockMode) {
    cancelBiometricPrompt()
    _uiState.update {
      it.copy(
        mode = mode,
        input = "",
        showInput = false,
        errorType = null,
      )
    }
  }

  fun clearInput() {
    cancelBiometricPrompt()
    _uiState.update { it.copy(input = "", showInput = false, errorType = null) }
  }

  fun unlock(
    repository: VaultRepository,
    sessionManager: com.aegisvault.app.vault.VaultSessionManager? = null,
    revealFortress: ((UnlockMode, CharArray) -> Boolean)? = null,
    onUnlocked: (VaultSession, Boolean) -> Unit,
  ) {
    val state = _uiState.value
    val callSlotId = repository.slotId
    val callTracker = backoffTracker
    if (state.isWorking || callTracker.isCoolingDown()) return

    val attemptEpoch = sessionManager?.beginUnlockAttempt()
    if (attemptEpoch != null && attemptEpoch < 0L) {
      clearInput()
      return
    }

    val chars = state.input.toCharArray()
    _uiState.update { it.copy(isWorking = true, errorType = null) }

    viewModelScope.launch {
      try {
        if (revealFortress != null && withContext(Dispatchers.Default) { revealFortress(state.mode, chars) }) {
          clearInput()
          _uiState.update { it.copy(isWorking = false) }
          return@launch
        }
        val result = if (state.mode == UnlockMode.PASSPHRASE) {
          repository.unlockWithPassphraseAsync(chars)
        } else {
          repository.unlockWithRecoveryCodeAsync(chars)
        }

        val stillSameSlot = boundSlotId == null || boundSlotId == callSlotId
        when (result) {
          is VaultOperationResult.Success -> {
            if (!stillSameSlot) {
              result.value.lock()
              return@launch
            }
            val requireReset = state.mode == UnlockMode.RECOVERY_CODE
            if (sessionManager != null) {
              val started = sessionManager.startSession(
                session = result.value,
                requireNewPassphrase = requireReset,
                attemptEpoch = attemptEpoch,
                repository = repository,
              )
              if (!started) {
                // startSession already wiped and locked result.value.
                clearInput()
                _uiState.update { it.copy(isWorking = false) }
                return@launch
              }
            }
            callTracker.reset()
            cooldownJob?.cancel()
            _uiState.update {
              it.copy(
                input = "",
                showInput = false,
                isWorking = false,
                errorType = null,
                cooldownSeconds = 0,
              )
            }
            onUnlocked(result.value, requireReset)
          }
          is VaultOperationResult.Failure -> {
            val errType = when (result.error) {
              VaultError.VAULT_NOT_FOUND -> UnlockErrorType.VAULT_MISSING
              VaultError.CORRUPTED_OR_INVALID_VAULT -> UnlockErrorType.CORRUPTED
              VaultError.NEWER_VERSION -> UnlockErrorType.NEWER_VERSION
              VaultError.HARDWARE_KEY_UNAVAILABLE -> UnlockErrorType.HARDWARE_KEY_MISSING
              VaultError.HARDWARE_KEY_TEMPORARY_ERROR -> UnlockErrorType.HARDWARE_KEY_TEMPORARY_ERROR
              VaultError.HARDWARE_KEY_MISMATCH -> UnlockErrorType.HARDWARE_KEY_MISMATCH
              else -> UnlockErrorType.GENERIC
            }
            val isHardwareFailure = errType == UnlockErrorType.HARDWARE_KEY_MISSING ||
              errType == UnlockErrorType.HARDWARE_KEY_TEMPORARY_ERROR ||
              errType == UnlockErrorType.HARDWARE_KEY_MISMATCH ||
              errType == UnlockErrorType.NEWER_VERSION
            if (isHardwareFailure) {
              if (stillSameSlot) {
                _uiState.update {
                  it.copy(
                    isWorking = false,
                    errorType = errType,
                  )
                }
              }
            } else {
              // Always record the failed attempt on the originating vault's backoff tracker.
              val delayMs = callTracker.recordFailure()
              if (stillSameSlot) {
                _uiState.update {
                  it.copy(
                    isWorking = false,
                    errorType = errType,
                    cooldownSeconds = ((delayMs + 999L) / 1000L).toInt(),
                  )
                }
                if (delayMs > 0L) {
                  startCooldownTicker()
                }
              }
            }
          }
        }
      } finally {
        MemoryWipe.zero(chars)
      }
    }
  }

  private fun startCooldownTicker() {
    val activeTracker = backoffTracker
    cooldownJob?.cancel()
    cooldownJob = viewModelScope.launch {
      while (backoffTracker === activeTracker) {
        val remaining = activeTracker.remainingDelayMs()
        if (remaining <= 0L) {
          _uiState.update { it.copy(cooldownSeconds = 0) }
          break
        }
        val seconds = ((remaining + 999L) / 1000L).toInt()
        _uiState.update { it.copy(cooldownSeconds = seconds) }
        delay(250L)
      }
    }
  }

  override fun onCleared() {
    cooldownJob?.cancel()
    cancelBiometricPrompt()
    clearInput()
    super.onCleared()
  }
}

enum class PassphraseUpdateError {
  TOO_SHORT,
  COMMON_PASSWORD,
  MISMATCH,
  FAILED,
  WAIT,
  HARDWARE_UNAVAILABLE,
  HARDWARE_TEMPORARY_ERROR,
  HARDWARE_KEY_MISMATCH,
}

data class PassphraseUpdateUiState(
  val currentPassphrase: String = "",
  val newPassphrase: String = "",
  val confirmPassphrase: String = "",
  val showPassphrase: Boolean = false,
  val strength: PassphraseStrength = PassphraseStrength.TOO_SHORT,
  val isWorking: Boolean = false,
  val error: PassphraseUpdateError? = null,
  val succeeded: Boolean = false,
  val biometricTurnedOff: Boolean = false,
  val isFortressRecoveryBlocked: Boolean = false,
)

class PassphraseUpdateViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(PassphraseUpdateUiState())
  val uiState: StateFlow<PassphraseUpdateUiState> = _uiState.asStateFlow()

  fun updateCurrentPassphrase(value: String) {
    _uiState.update { it.copy(currentPassphrase = value, error = null, succeeded = false) }
  }

  fun updateNewPassphrase(value: String) {
    _uiState.update {
      it.copy(
        newPassphrase = value,
        strength = PassphraseValidator.evaluateStrength(value),
        error = null,
        succeeded = false,
      )
    }
  }

  fun updateConfirmPassphrase(value: String) {
    _uiState.update { it.copy(confirmPassphrase = value, error = null, succeeded = false) }
  }

  fun toggleShowPassphrase() {
    _uiState.update { it.copy(showPassphrase = !it.showPassphrase) }
  }

  fun clear() {
    _uiState.value = PassphraseUpdateUiState()
  }

  fun saveAfterRecovery(
    repository: VaultRepository,
    session: VaultSession,
    onDone: () -> Unit,
  ) {
    val state = _uiState.value
    if (state.isWorking) return
    val validationError = validateNewPair(state)
    if (validationError != null) {
      _uiState.update { it.copy(error = validationError) }
      return
    }
    val newChars = state.newPassphrase.toCharArray()
    val hadBiometric = repository.hasBiometricEnvelope()
    _uiState.update { it.copy(isWorking = true, error = null, isFortressRecoveryBlocked = false) }
    viewModelScope.launch {
      try {
        when (val res = repository.setNewPassphraseForSessionAsync(session, newChars)) {
          is VaultOperationResult.Success -> {
            clear()
            onDone()
            if (hadBiometric) {
              _uiState.update { it.copy(biometricTurnedOff = true) }
            }
          }
          is VaultOperationResult.Failure -> {
            val err = when (res.error) {
              VaultError.FORTRESS_HARDWARE_UNAVAILABLE,
              VaultError.HARDWARE_KEY_UNAVAILABLE,
              -> PassphraseUpdateError.HARDWARE_UNAVAILABLE
              VaultError.HARDWARE_KEY_TEMPORARY_ERROR -> PassphraseUpdateError.HARDWARE_TEMPORARY_ERROR
              VaultError.HARDWARE_KEY_MISMATCH -> PassphraseUpdateError.HARDWARE_KEY_MISMATCH
              else -> PassphraseUpdateError.FAILED
            }
            val blockedFortressRecovery = session.securityMode == SecurityMode.HARDWARE_BOUND && (
              err == PassphraseUpdateError.HARDWARE_UNAVAILABLE ||
                err == PassphraseUpdateError.HARDWARE_TEMPORARY_ERROR
              )
            _uiState.update {
              it.copy(
                isWorking = false,
                error = err,
                isFortressRecoveryBlocked = blockedFortressRecovery,
              )
            }
          }
        }
      } finally {
        MemoryWipe.zero(newChars)
      }
    }
  }

  /**
   * Lets a Fortress recovery session continue without saving a new passphrase envelope or
   * converting the vault to Standard mode.
   */
  fun continueWithoutNewPassphrase(
    sessionManager: com.aegisvault.app.vault.VaultSessionManager,
    onDone: () -> Unit,
  ) {
    clear()
    sessionManager.continueWithoutNewPassphraseForSession()
    onDone()
  }

  fun changePassphrase(repository: VaultRepository, tracker: UnlockBackoffTracker) {
    val state = _uiState.value
    if (state.isWorking) return
    val validationError = validateNewPair(state)
    if (validationError != null) {
      _uiState.update { it.copy(error = validationError) }
      return
    }
    if (tracker.isCoolingDown()) {
      _uiState.update { it.copy(currentPassphrase = "", error = PassphraseUpdateError.WAIT) }
      return
    }
    val currentChars = state.currentPassphrase.toCharArray()
    val newChars = state.newPassphrase.toCharArray()
    val hadBiometric = repository.hasBiometricEnvelope()
    _uiState.update { it.copy(isWorking = true, error = null, succeeded = false, biometricTurnedOff = false) }
    viewModelScope.launch {
      try {
        when (val res = repository.changePassphraseAsync(currentChars, newChars)) {
          is VaultOperationResult.Success -> {
            _uiState.value = PassphraseUpdateUiState(succeeded = true, biometricTurnedOff = hadBiometric)
          }
          is VaultOperationResult.Failure -> {
            if (res.error == VaultError.UNLOCK_FAILED) tracker.recordFailure()
            val err = when (res.error) {
              VaultError.FORTRESS_HARDWARE_UNAVAILABLE,
              VaultError.HARDWARE_KEY_UNAVAILABLE,
              -> PassphraseUpdateError.HARDWARE_UNAVAILABLE
              VaultError.HARDWARE_KEY_TEMPORARY_ERROR -> PassphraseUpdateError.HARDWARE_TEMPORARY_ERROR
              VaultError.HARDWARE_KEY_MISMATCH -> PassphraseUpdateError.HARDWARE_KEY_MISMATCH
              else -> PassphraseUpdateError.FAILED
            }
            _uiState.update { it.copy(isWorking = false, error = err) }
          }
        }
      } finally {
        MemoryWipe.zero(currentChars)
        MemoryWipe.zero(newChars)
      }
    }
  }

  private fun validateNewPair(state: PassphraseUpdateUiState): PassphraseUpdateError? {
    return when (PassphraseValidator.validate(state.newPassphrase)) {
      PassphraseValidationResult.TooShort -> PassphraseUpdateError.TOO_SHORT
      PassphraseValidationResult.CommonPassword -> PassphraseUpdateError.COMMON_PASSWORD
      is PassphraseValidationResult.Valid -> {
        if (state.newPassphrase != state.confirmPassphrase) PassphraseUpdateError.MISMATCH else null
      }
    }
  }

  override fun onCleared() {
    clear()
    super.onCleared()
  }
}

data class PlaceholderScreenUiState(
  val isLocked: Boolean = true,
  val hasUnfinishedSetup: Boolean = false,
  val unfinishedSlots: List<VaultSlot> = emptyList(),
  val targetRemoveSlot: VaultSlot? = null,
  val showRemoveUnfinishedDialog: Boolean = false,
  val removeUnfinishedError: Boolean = false,
)

class WelcomeViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(PlaceholderScreenUiState())
  val uiState: StateFlow<PlaceholderScreenUiState> = _uiState.asStateFlow()

  fun syncUnfinishedSetup(repository: VaultRepository) {
    _uiState.update {
      it.copy(
        hasUnfinishedSetup = repository.hasUnfinishedSetupArtifacts(),
      )
    }
  }

  fun syncUnfinishedSetup(registry: VaultRegistry) {
    viewModelScope.launch(Dispatchers.IO) {
      val unfinished = registry.snapshot().unfinishedSlots.map { it.slot }
      _uiState.update {
        it.copy(
          hasUnfinishedSetup = unfinished.isNotEmpty(),
          unfinishedSlots = unfinished,
        )
      }
    }
  }

  fun requestRemoveUnfinishedSetup(slot: VaultSlot? = null) {
    _uiState.update {
      it.copy(
        targetRemoveSlot = slot ?: it.unfinishedSlots.firstOrNull(),
        showRemoveUnfinishedDialog = true,
        removeUnfinishedError = false,
      )
    }
  }

  fun dismissRemoveUnfinishedSetup() {
    _uiState.update { it.copy(showRemoveUnfinishedDialog = false, targetRemoveSlot = null) }
  }

  fun confirmRemoveUnfinishedSetup(repository: VaultRepository) {
    val removed = repository.removeUnfinishedSetup()
    _uiState.update {
      it.copy(
        showRemoveUnfinishedDialog = false,
        hasUnfinishedSetup = repository.hasUnfinishedSetupArtifacts(),
        removeUnfinishedError = !removed,
      )
    }
  }

  fun confirmRemoveUnfinishedSetup(registry: VaultRegistry, onDone: () -> Unit = {}) {
    val targetSlot = _uiState.value.targetRemoveSlot ?: _uiState.value.unfinishedSlots.firstOrNull()
    if (targetSlot == null) {
      dismissRemoveUnfinishedSetup()
      return
    }
    viewModelScope.launch(Dispatchers.IO) {
      val removed = registry.repositoryFor(targetSlot).removeUnfinishedSetup()
      val remaining = registry.snapshot().unfinishedSlots.map { it.slot }
      _uiState.update {
        it.copy(
          showRemoveUnfinishedDialog = false,
          targetRemoveSlot = null,
          hasUnfinishedSetup = remaining.isNotEmpty(),
          unfinishedSlots = remaining,
          removeUnfinishedError = !removed,
        )
      }
      withContext(Dispatchers.Main) {
        onDone()
      }
    }
  }
}
