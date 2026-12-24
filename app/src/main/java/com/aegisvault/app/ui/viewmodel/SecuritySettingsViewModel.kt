package com.aegisvault.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import com.aegisvault.app.platform.WindowSecurityState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SecuritySettingsUiState(
  val flagSecureApplied: Boolean = true,
  val skippedForDebugEmulator: Boolean = false,
)

class SecuritySettingsViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(SecuritySettingsUiState())
  val uiState: StateFlow<SecuritySettingsUiState> = _uiState.asStateFlow()

  fun updateWindowSecurityState(state: WindowSecurityState) {
    _uiState.value = SecuritySettingsUiState(
      flagSecureApplied = state.flagSecureApplied,
      skippedForDebugEmulator = state.skippedForDebugEmulator,
    )
  }
}
