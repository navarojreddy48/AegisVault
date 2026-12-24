package com.aegisvault.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlaceholderScreenUiState(
  val isLocked: Boolean = true,
)

class WelcomeViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(PlaceholderScreenUiState())
  val uiState: StateFlow<PlaceholderScreenUiState> = _uiState.asStateFlow()
}

class CreateVaultViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(PlaceholderScreenUiState())
  val uiState: StateFlow<PlaceholderScreenUiState> = _uiState.asStateFlow()
}

class UnlockViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(PlaceholderScreenUiState())
  val uiState: StateFlow<PlaceholderScreenUiState> = _uiState.asStateFlow()
}

class ItemViewerViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(PlaceholderScreenUiState(isLocked = false))
  val uiState: StateFlow<PlaceholderScreenUiState> = _uiState.asStateFlow()
}

class NoteEditorViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(PlaceholderScreenUiState(isLocked = false))
  val uiState: StateFlow<PlaceholderScreenUiState> = _uiState.asStateFlow()
}

class BackupRecoveryViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(PlaceholderScreenUiState(isLocked = false))
  val uiState: StateFlow<PlaceholderScreenUiState> = _uiState.asStateFlow()
}
