package com.aegisvault.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.vault.PassphraseStrength
import com.aegisvault.app.vault.PassphraseValidationResult
import com.aegisvault.app.vault.PassphraseValidator
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import kotlinx.coroutines.Job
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
  val passphrase: String = "",
  val confirmPassphrase: String = "",
  val showPassphrase: Boolean = false,
  val strength: PassphraseStrength = PassphraseStrength.TOO_SHORT,
  val isWorking: Boolean = false,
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
  INTERRUPTED_RESTART,
}

class CreateVaultViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(CreateVaultUiState())
  val uiState: StateFlow<CreateVaultUiState> = _uiState.asStateFlow()

  private var preparedVault: VaultRepository.PreparedVault? = null
  private var recoveryCodeChars: CharArray? = null
  private var createAttemptEpoch: Long? = null
  private var sessionManagerRef: com.aegisvault.app.vault.VaultSessionManager? = null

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
    _uiState.update { it.copy(isWorking = true, errorType = null) }

    viewModelScope.launch {
      try {
        when (val result = repository.prepareStandardVaultAsync(passChars)) {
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

    _uiState.update { it.copy(isWorking = true, errorType = null) }
    viewModelScope.launch {
      val commitResult = repository.commitPreparedVaultAsync(prepared)
      when (commitResult) {
        is VaultOperationResult.Success -> {
          val session = commitResult.value
          if (manager != null) {
            val started = manager.startSession(
              session = session,
              requireNewPassphrase = false,
              attemptEpoch = epoch,
            )
            if (!started) {
              // startSession already locked the session.
              prepared.wipe(lockSession = false)
              preparedVault = null
              MemoryWipe.zero(recoveryCodeChars)
              recoveryCodeChars = null
              createAttemptEpoch = null
              _uiState.value = CreateVaultUiState(errorType = CreateVaultError.INTERRUPTED_RESTART)
              return@launch
            }
          }
          prepared.wipe(lockSession = false)
          preparedVault = null
          clearSensitiveState(lockPendingSession = false)
          onCompleted(session)
        }
        is VaultOperationResult.Failure -> {
          val err = if (commitResult.error == VaultError.VAULT_ALREADY_EXISTS) {
            CreateVaultError.VAULT_ALREADY_EXISTS
          } else {
            CreateVaultError.CREATE_FAILED
          }
          clearSensitiveState(lockPendingSession = true)
          _uiState.update { it.copy(isWorking = false, errorType = err) }
        }
      }
    }
  }

  /**
   * Called when the app leaves the foreground, screen turns off, or inactivity timeout fires
   * while vault creation is active. Wipes all pending keys, recovery code, and passphrases
   * without writing anything to disk, and returns to ENTER_PASSPHRASE.
   */
  fun onSetupInterrupted() {
    sessionManagerRef?.endPendingCreation()
    preparedVault?.wipe(lockSession = true)
    preparedVault = null
    MemoryWipe.zero(recoveryCodeChars)
    recoveryCodeChars = null
    createAttemptEpoch = null
    _uiState.value = CreateVaultUiState(errorType = CreateVaultError.INTERRUPTED_RESTART)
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
      preparedVault?.wipe(lockSession = true)
      preparedVault = null
    }
    createAttemptEpoch = null
    MemoryWipe.zero(recoveryCodeChars)
    recoveryCodeChars = null
    _uiState.value = CreateVaultUiState()
  }

  override fun onCleared() {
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
  VAULT_MISSING,
}

data class UnlockUiState(
  val mode: UnlockMode = UnlockMode.PASSPHRASE,
  val input: String = "",
  val showInput: Boolean = false,
  val isWorking: Boolean = false,
  val errorType: UnlockErrorType? = null,
  val cooldownSeconds: Int = 0,
  val vaultExists: Boolean = true,
)

class UnlockViewModel : ViewModel() {
  private val backoffTracker = UnlockBackoffTracker { System.nanoTime() / 1_000_000L }
  private var cooldownJob: Job? = null

  private val _uiState = MutableStateFlow(UnlockUiState())
  val uiState: StateFlow<UnlockUiState> = _uiState.asStateFlow()

  fun syncVaultExists(exists: Boolean) {
    _uiState.update { it.copy(vaultExists = exists) }
  }

  fun updateInput(value: String) {
    _uiState.update { it.copy(input = value, errorType = null) }
  }

  fun toggleShowInput() {
    _uiState.update { it.copy(showInput = !it.showInput) }
  }

  fun switchMode(mode: UnlockMode) {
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
    _uiState.update { it.copy(input = "", showInput = false, errorType = null) }
  }

  fun unlock(
    repository: VaultRepository,
    sessionManager: com.aegisvault.app.vault.VaultSessionManager? = null,
    onUnlocked: (VaultSession, Boolean) -> Unit,
  ) {
    val state = _uiState.value
    if (state.isWorking || backoffTracker.isCoolingDown()) return

    val attemptEpoch = sessionManager?.beginUnlockAttempt()
    if (attemptEpoch != null && attemptEpoch < 0L) {
      clearInput()
      return
    }

    val chars = state.input.toCharArray()
    _uiState.update { it.copy(isWorking = true, errorType = null) }

    viewModelScope.launch {
      try {
        val result = if (state.mode == UnlockMode.PASSPHRASE) {
          repository.unlockWithPassphraseAsync(chars)
        } else {
          repository.unlockWithRecoveryCodeAsync(chars)
        }

        when (result) {
          is VaultOperationResult.Success -> {
            val requireReset = state.mode == UnlockMode.RECOVERY_CODE
            if (sessionManager != null) {
              val started = sessionManager.startSession(
                session = result.value,
                requireNewPassphrase = requireReset,
                attemptEpoch = attemptEpoch,
              )
              if (!started) {
                // startSession already wiped and locked result.value.
                clearInput()
                _uiState.update { it.copy(isWorking = false) }
                return@launch
              }
            }
            backoffTracker.reset()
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
              else -> UnlockErrorType.GENERIC
            }
            val delayMs = backoffTracker.recordFailure()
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
      } finally {
        MemoryWipe.zero(chars)
      }
    }
  }

  private fun startCooldownTicker() {
    cooldownJob?.cancel()
    cooldownJob = viewModelScope.launch {
      while (true) {
        val remaining = backoffTracker.remainingDelayMs()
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
    clearInput()
    super.onCleared()
  }
}

enum class PassphraseUpdateError {
  TOO_SHORT,
  COMMON_PASSWORD,
  MISMATCH,
  FAILED,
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
    _uiState.update { it.copy(isWorking = true, error = null) }
    viewModelScope.launch {
      try {
        when (repository.setNewPassphraseForSessionAsync(session, newChars)) {
          is VaultOperationResult.Success -> {
            clear()
            onDone()
          }
          is VaultOperationResult.Failure -> {
            _uiState.update { it.copy(isWorking = false, error = PassphraseUpdateError.FAILED) }
          }
        }
      } finally {
        MemoryWipe.zero(newChars)
      }
    }
  }

  fun changePassphrase(repository: VaultRepository) {
    val state = _uiState.value
    if (state.isWorking) return
    val validationError = validateNewPair(state)
    if (validationError != null) {
      _uiState.update { it.copy(error = validationError) }
      return
    }
    val currentChars = state.currentPassphrase.toCharArray()
    val newChars = state.newPassphrase.toCharArray()
    _uiState.update { it.copy(isWorking = true, error = null, succeeded = false) }
    viewModelScope.launch {
      try {
        when (repository.changePassphraseAsync(currentChars, newChars)) {
          is VaultOperationResult.Success -> {
            _uiState.value = PassphraseUpdateUiState(succeeded = true)
          }
          is VaultOperationResult.Failure -> {
            _uiState.update { it.copy(isWorking = false, error = PassphraseUpdateError.FAILED) }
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
)

class WelcomeViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(PlaceholderScreenUiState())
  val uiState: StateFlow<PlaceholderScreenUiState> = _uiState.asStateFlow()
}
