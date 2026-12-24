package com.aegisvault.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import com.aegisvault.app.platform.WindowSecurityState
import com.aegisvault.app.vault.AutoLockTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class SecuritySettingsUiState(
  val flagSecureApplied: Boolean = true,
  val skippedForDebugEmulator: Boolean = false,
  val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.DEFAULT,
  val isUnlocked: Boolean = false,
)

class SecuritySettingsViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(SecuritySettingsUiState())
  val uiState: StateFlow<SecuritySettingsUiState> = _uiState.asStateFlow()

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
}
