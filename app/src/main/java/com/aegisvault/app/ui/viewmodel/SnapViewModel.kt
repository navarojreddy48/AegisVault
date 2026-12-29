package com.aegisvault.app.ui.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.vault.SessionBinding
import com.aegisvault.app.vault.SnapImport
import com.aegisvault.app.vault.SnapResult
import com.aegisvault.app.vault.VaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SnapUiState(
  val savedCount: Int = 0,
  val isBusy: Boolean = false,
  @param:StringRes val errorRes: Int? = null,
)

/** Photos taken while the vault is locked. No picture or preview is kept after it is encrypted. */
class SnapViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(SnapUiState())
  val uiState: StateFlow<SnapUiState> = _uiState.asStateFlow()

  fun reset() {
    _uiState.value = SnapUiState()
  }

  fun onCaptureStarted() = _uiState.update { it.copy(isBusy = true, errorRes = null) }

  fun onCaptureFailed() = _uiState.update { it.copy(isBusy = false, errorRes = R.string.camera_capture_error) }

  /** Takes ownership of [jpeg] and wipes it. */
  fun onCaptured(repository: VaultRepository, jpeg: ByteArray, rotationDegrees: Int) {
    val takenAt = System.currentTimeMillis()
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) {
        val page = CapturedPhotos.prepare(jpeg, rotationDegrees)?.first ?: return@withContext SnapResult.FAILED
        try {
          repository.snapInbox.add(page.bytes, takenAt)
        } catch (_: OutOfMemoryError) {
          SnapResult.FAILED
        } finally {
          MemoryWipe.zero(page.bytes)
        }
      }
      _uiState.update {
        when (result) {
          SnapResult.SAVED -> it.copy(isBusy = false, savedCount = it.savedCount + 1)
          SnapResult.FULL -> it.copy(isBusy = false, errorRes = R.string.snap_error_full)
          SnapResult.LOW_STORAGE -> it.copy(isBusy = false, errorRes = R.string.organizer_low_storage)
          SnapResult.FAILED -> it.copy(isBusy = false, errorRes = R.string.snap_error)
        }
      }
    }
  }

  fun importWaiting(binding: SessionBinding, onDone: (SnapImport) -> Unit) {
    viewModelScope.launch {
      val result = withContext(Dispatchers.IO) { binding.repository.snapInbox.importAll(binding.repository, binding.session) }
      if (binding.session.isActive) onDone(result)
    }
  }

  fun setEnabled(binding: SessionBinding, enabled: Boolean, onDone: (Boolean) -> Unit) {
    viewModelScope.launch {
      val changed = withContext(Dispatchers.IO) {
        val inbox = binding.repository.snapInbox
        if (enabled) {
          inbox.enable(binding.session)
        } else {
          inbox.importAll(binding.repository, binding.session)
          inbox.disable()
        }
      }
      onDone(changed)
    }
  }
}
