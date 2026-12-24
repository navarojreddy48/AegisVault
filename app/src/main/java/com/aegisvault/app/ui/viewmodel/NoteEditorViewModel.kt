package com.aegisvault.app.ui.viewmodel

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class NoteEditorUiState(
  val isLoading: Boolean = false,
  val isSaving: Boolean = false,
  val currentObjectIdHex: String? = null,
  val savedMetadata: VaultItemMetadata? = null,
  val title: String = "",
  val body: String = "",
  val savedTitle: String = "",
  val savedBody: String = "",
  val showUnsavedDialog: Boolean = false,
  val loadError: Boolean = false,
  val statusMessageRes: Int? = null,
  val statusIsError: Boolean = false,
  val export: ExportUiState = ExportUiState(),
) {
  val isDirty: Boolean get() = title != savedTitle || body != savedBody
  val hasContent: Boolean get() = title.isNotBlank() || body.isNotBlank()
}

/**
 * In-memory encrypted note editor. Never writes plaintext to disk, cache, SharedPreferences,
 * or saved instance state. Every save writes a brand-new encrypted object with a NEW DEK.
 */
class NoteEditorViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(NoteEditorUiState())
  val uiState: StateFlow<NoteEditorUiState> = _uiState.asStateFlow()

  private var loadedForKey: String? = null
  private var exportAuthorizedItemId: String? = null

  fun openNewNote() {
    if (loadedForKey == NEW_NOTE_KEY) return
    loadedForKey = NEW_NOTE_KEY
    exportAuthorizedItemId = null
    _uiState.value = NoteEditorUiState()
  }

  fun loadExistingNote(
    repository: VaultRepository,
    session: VaultSession,
    objectIdHex: String,
  ) {
    if (loadedForKey == objectIdHex && !_uiState.value.loadError) return
    loadedForKey = objectIdHex
    exportAuthorizedItemId = null
    _uiState.value = NoteEditorUiState(isLoading = true, currentObjectIdHex = objectIdHex)

    viewModelScope.launch {
      val itemResult = withContext(Dispatchers.IO) {
        repository.findDashboardItemById(session, objectIdHex)
      }
      if (!session.isActive) {
        clearAll()
        return@launch
      }
      val item = when (itemResult) {
        is VaultOperationResult.Success -> {
          if (itemResult.value.isDamaged) {
            _uiState.update { it.copy(isLoading = false, loadError = true) }
            return@launch
          }
          itemResult.value.metadata
        }
        is VaultOperationResult.Failure -> {
          _uiState.update { it.copy(isLoading = false, loadError = true) }
          return@launch
        }
      }

      val decResult = repository.readDecryptedItemBytesAsync(session, item)
      if (!session.isActive) {
        clearAll()
        return@launch
      }
      when (decResult) {
        is VaultOperationResult.Success -> {
          val plaintextBytes = decResult.value
          try {
            val text = String(plaintextBytes, Charsets.UTF_8)
            _uiState.value = NoteEditorUiState(
              isLoading = false,
              currentObjectIdHex = item.objectFileName(),
              savedMetadata = item,
              title = item.name,
              body = text,
              savedTitle = item.name,
              savedBody = text,
            )
          } finally {
            MemoryWipe.zero(plaintextBytes)
          }
        }
        is VaultOperationResult.Failure -> {
          _uiState.update { it.copy(isLoading = false, loadError = true) }
        }
      }
    }
  }

  fun updateTitle(value: String) {
    _uiState.update { it.copy(title = value, statusMessageRes = null, statusIsError = false) }
  }

  fun updateBody(value: String) {
    _uiState.update { it.copy(body = value, statusMessageRes = null, statusIsError = false) }
  }

  fun saveNote(
    repository: VaultRepository,
    session: VaultSession,
    onSaved: (() -> Unit)? = null,
  ) {
    val state = _uiState.value
    if (state.isSaving || !session.isActive) return

    val bodyBytes = state.body.toByteArray(Charsets.UTF_8)
    if (bodyBytes.size > VaultConstants.MAX_NOTE_BODY_BYTES) {
      MemoryWipe.zero(bodyBytes)
      _uiState.update {
        it.copy(
          showUnsavedDialog = false,
          statusMessageRes = R.string.note_editor_too_large,
          statusIsError = true,
        )
      }
      return
    }

    _uiState.update {
      it.copy(isSaving = true, showUnsavedDialog = false, statusMessageRes = null, statusIsError = false)
    }

    viewModelScope.launch {
      try {
        val result = repository.saveNoteAsync(
          session = session,
          existingObjectIdHex = state.currentObjectIdHex,
          title = state.title,
          bodyBytes = bodyBytes,
        )
        if (!session.isActive) {
          clearAll()
          return@launch
        }
        when (result) {
          is VaultOperationResult.Success -> {
            val saved = result.value
            loadedForKey = saved.objectFileName()
            _uiState.update {
              it.copy(
                isSaving = false,
                currentObjectIdHex = saved.objectFileName(),
                savedMetadata = saved,
                title = saved.name,
                savedTitle = saved.name,
                savedBody = state.body,
                statusMessageRes = R.string.note_editor_saved,
                statusIsError = false,
              )
            }
            onSaved?.invoke()
          }
          is VaultOperationResult.Failure -> {
            val msgRes = if (result.error == VaultError.FILE_TOO_LARGE) {
              R.string.note_editor_too_large
            } else {
              R.string.note_editor_save_error
            }
            _uiState.update {
              it.copy(isSaving = false, statusMessageRes = msgRes, statusIsError = true)
            }
          }
        }
      } finally {
        MemoryWipe.zero(bodyBytes)
      }
    }
  }

  /**
   * Called synchronously by VaultSessionManager's before-lock hook BEFORE session keys are wiped.
   * Saves any dirty note encrypted with a new DEK; if saving fails, discards silently and NEVER
   * writes plaintext to disk.
   */
  fun saveDirtyNoteSynchronouslyBeforeLock(
    repository: VaultRepository,
    session: VaultSession,
  ) {
    val state = _uiState.value
    if (!state.isDirty || !state.hasContent || state.loadError || !session.isActive) {
      return
    }
    val bodyBytes = state.body.toByteArray(Charsets.UTF_8)
    try {
      if (bodyBytes.size <= VaultConstants.MAX_NOTE_BODY_BYTES) {
        repository.saveNote(
          session = session,
          existingObjectIdHex = state.currentObjectIdHex,
          title = state.title,
          bodyBytes = bodyBytes,
        )
      }
    } finally {
      MemoryWipe.zero(bodyBytes)
      clearAll()
    }
  }

  fun requestBack(onConfirmLeave: () -> Unit) {
    if (_uiState.value.isDirty && _uiState.value.hasContent) {
      _uiState.update { it.copy(showUnsavedDialog = true) }
    } else {
      clearAll()
      onConfirmLeave()
    }
  }

  fun dismissUnsavedDialog() {
    _uiState.update { it.copy(showUnsavedDialog = false) }
  }

  fun discardAndLeave(onLeave: () -> Unit) {
    clearAll()
    onLeave()
  }

  fun requestExport() {
    if (_uiState.value.savedMetadata == null) return
    _uiState.update { it.copy(export = ExportUiState(step = ExportDialogStep.WARNING)) }
  }

  fun proceedToExportReauth() {
    _uiState.update { it.copy(export = ExportUiState(step = ExportDialogStep.REAUTH)) }
  }

  fun updateExportPassphrase(value: String) {
    _uiState.update { it.copy(export = it.export.copy(passphraseInput = value, errorRes = null)) }
  }

  fun toggleExportPassphraseVisibility() {
    _uiState.update { it.copy(export = it.export.copy(showPassphrase = !it.export.showPassphrase)) }
  }

  fun dismissExportDialog() {
    if (_uiState.value.export.step == ExportDialogStep.EXPORTING) return
    exportAuthorizedItemId = null
    _uiState.update { it.copy(export = ExportUiState()) }
  }

  fun verifyPassphraseForExport(
    repository: VaultRepository,
    onAuthorized: (VaultItemMetadata) -> Unit,
  ) {
    val item = _uiState.value.savedMetadata ?: return
    val current = _uiState.value.export
    if (current.isVerifying) return
    val chars = current.passphraseInput.toCharArray()
    _uiState.update { it.copy(export = it.export.copy(isVerifying = true, errorRes = null)) }
    viewModelScope.launch {
      try {
        val ok = repository.verifyPassphraseAsync(chars)
        if (ok) {
          exportAuthorizedItemId = item.objectFileName()
          _uiState.update { it.copy(export = ExportUiState(step = ExportDialogStep.NONE)) }
          onAuthorized(item)
        } else {
          _uiState.update {
            it.copy(
              export = it.export.copy(
                isVerifying = false,
                passphraseInput = "",
                errorRes = R.string.export_reauth_error,
              ),
            )
          }
        }
      } finally {
        MemoryWipe.zero(chars)
      }
    }
  }

  fun performExportWrite(
    uri: Uri,
    contentResolver: ContentResolver,
    repository: VaultRepository,
    session: VaultSession,
  ) {
    val item = _uiState.value.savedMetadata ?: return
    if (exportAuthorizedItemId != item.objectFileName()) {
      exportAuthorizedItemId = null
      return
    }
    exportAuthorizedItemId = null
    _uiState.update { it.copy(export = ExportUiState(step = ExportDialogStep.EXPORTING)) }

    viewModelScope.launch {
      val outcome = withContext(Dispatchers.IO) {
        try {
          val stream = contentResolver.openOutputStream(uri, "w")
            ?: throw IOException("Unable to open destination stream.")
          val result = stream.use { out ->
            repository.writeVerifiedExportAsync(session, item, out)
          }
          if (result is VaultOperationResult.Success) {
            Pair(R.string.export_success, false)
          } else {
            val deleted = runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }.getOrDefault(false)
            Pair(if (deleted) R.string.export_failed_deleted else R.string.export_failed_manual_delete, true)
          }
        } catch (_: Exception) {
          val deleted = runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }.getOrDefault(false)
          Pair(if (deleted) R.string.export_failed_deleted else R.string.export_failed_manual_delete, true)
        }
      }
      if (!session.isActive) {
        clearAll()
        return@launch
      }
      _uiState.update {
        it.copy(
          export = ExportUiState(
            step = ExportDialogStep.NONE,
            statusMessageRes = outcome.first,
            statusIsError = outcome.second,
          ),
        )
      }
    }
  }

  fun showExportPickerUnavailable() {
    exportAuthorizedItemId = null
    _uiState.update {
      it.copy(
        export = ExportUiState(
          step = ExportDialogStep.NONE,
          statusMessageRes = R.string.export_picker_unavailable,
          statusIsError = true,
        ),
      )
    }
  }

  fun clearAll() {
    loadedForKey = null
    exportAuthorizedItemId = null
    _uiState.value = NoteEditorUiState()
  }

  override fun onCleared() {
    clearAll()
    super.onCleared()
  }

  private companion object {
    const val NEW_NOTE_KEY = "__new__"
  }
}
