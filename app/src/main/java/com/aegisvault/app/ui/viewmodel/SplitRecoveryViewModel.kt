package com.aegisvault.app.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.RecoveryCodeSplitter
import com.aegisvault.app.vault.SessionBinding
import com.aegisvault.app.vault.VaultOperationResult
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SplitRecoveryUiState(
  val isOpen: Boolean = false,
  val input: String = "",
  val isBusy: Boolean = false,
  @param:StringRes val errorRes: Int? = null,
  /** Empty until the code has been checked. */
  val parts: List<String> = emptyList(),
  val shownPart: Int = 0,
) {
  override fun toString(): String = "SplitRecoveryUiState(hidden)"
}

/** The parts exist only in memory while they are being written down. */
class SplitRecoveryViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(SplitRecoveryUiState())
  val uiState: StateFlow<SplitRecoveryUiState> = _uiState.asStateFlow()
  private val epoch = AtomicInteger(0)

  fun open() {
    _uiState.value = SplitRecoveryUiState(isOpen = true)
  }

  fun updateInput(value: String) = _uiState.update { if (it.isBusy) it else it.copy(input = value, errorRes = null) }

  /** Splits only a code that really opens this vault. */
  fun split(binding: SessionBinding) {
    val state = _uiState.value
    if (state.isBusy || !state.isOpen || state.parts.isNotEmpty()) return
    val startedAt = epoch.get()
    val chars = state.input.toCharArray()
    _uiState.update { it.copy(isBusy = true, errorRes = null) }
    viewModelScope.launch {
      val parts = withContext(Dispatchers.Default) {
        try {
          when (val opened = binding.repository.unlockWithRecoveryCode(chars)) {
            is VaultOperationResult.Success -> {
              opened.value.lock()
              RecoveryCodeSplitter.split(chars)
            }
            is VaultOperationResult.Failure -> null
          }
        } finally {
          MemoryWipe.zero(chars)
        }
      }
      if (epoch.get() != startedAt || !binding.session.isActive) return@launch
      _uiState.update {
        if (parts == null) {
          it.copy(isBusy = false, errorRes = R.string.split_error_code)
        } else {
          SplitRecoveryUiState(isOpen = true, parts = parts)
        }
      }
    }
  }

  fun showPart(index: Int) = _uiState.update { if (index in it.parts.indices) it.copy(shownPart = index) else it }

  fun close() {
    epoch.incrementAndGet()
    _uiState.value = SplitRecoveryUiState()
  }
}
