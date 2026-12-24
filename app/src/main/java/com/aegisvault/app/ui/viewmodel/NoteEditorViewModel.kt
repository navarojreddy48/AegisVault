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
import java.util.concurrent.atomic.AtomicInteger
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

  private val clearEpoch = AtomicInteger(0)
  private val saveLock = Any()
  private var loadedForKey: String? = null
  private var exportAuthorizedItemId: String? = null
  private var latestSavedObjectIdHex: String? = null
  private var latestSavedTitle: String = ""
  private var latestSavedBody: String = ""
  private var hasSavedSnapshot: Boolean = false

  fun openNewNote() {
    if (loadedForKey == NEW_NOTE_KEY) return
    clearEpoch.incrementAndGet()
    synchronized(saveLock) {
      loadedForKey = NEW_NOTE_KEY
      exportAuthorizedItemId = null
      latestSavedObjectIdHex = null
      latestSavedTitle = ""
      latestSavedBody = ""
      hasSavedSnapshot = false
      _uiState.value = NoteEditorUiState()
    }
  }

  fun loadExistingNote(
    repository: VaultRepository,
    session: VaultSession,
    objectIdHex: String,
  ) {
    if (loadedForKey == objectIdHex && !_uiState.value.loadError) return
    val epoch = clearEpoch.incrementAndGet()
    loadedForKey = objectIdHex
    exportAuthorizedItemId = null
    _uiState.value = NoteEditorUiState(isLoading = true, currentObjectIdHex = objectIdHex)

    viewModelScope.launch {
      val itemResult = withContext(Dispatchers.IO) {
        repository.findDashboardItemById(session, objectIdHex)
      }
      if (!isStillValid(session, epoch)) return@launch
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
      if (!isStillValid(session, epoch)) {
        if (decResult is VaultOperationResult.Success) {
          MemoryWipe.zero(decResult.value)
        }
        return@launch
      }
      when (decResult) {
        is VaultOperationResult.Success -> {
          val plaintextBytes = decResult.value
          try {
            val text = String(plaintextBytes, Charsets.UTF_8)
            synchronized(saveLock) {
              if (!isStillValid(session, epoch)) return@synchronized
              latestSavedObjectIdHex = item.objectFileName()
              latestSavedTitle = item.name
              latestSavedBody = text
              hasSavedSnapshot = true
              _uiState.value = NoteEditorUiState(
                isLoading = false,
                currentObjectIdHex = item.objectFileName(),
                savedMetadata = item,
                title = item.name,
                body = text,
                savedTitle = item.name,
                savedBody = text,
              )
            }
          } finally {
            MemoryWipe.zero(plaintextBytes)
          }
        }
        is VaultOperationResult.Failure -> {
          if (isStillValid(session, epoch)) {
            _uiState.update { it.copy(isLoading = false, loadError = true) }
          }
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

    val snapshotTitle = state.title
    val snapshotBody = state.body
    val epoch = clearEpoch.get()
    _uiState.update {
      it.copy(isSaving = true, showUnsavedDialog = false, statusMessageRes = null, statusIsError = false)
    }

    viewModelScope.launch {
      try {
        var didApply = false
        var failureError: VaultError? = null
        withContext(Dispatchers.IO) {
          synchronized(saveLock) {
            if (!isStillValid(session, epoch)) {
              failureError = VaultError.UNLOCK_FAILED
              return@synchronized
            }
            val existingId = latestSavedObjectIdHex ?: _uiState.value.currentObjectIdHex
            val result = repository.saveNote(
              session = session,
              existingObjectIdHex = existingId,
              title = snapshotTitle,
              bodyBytes = bodyBytes,
            )
            when (result) {
              is VaultOperationResult.Success -> {
                val saved = result.value
                latestSavedObjectIdHex = saved.objectFileName()
                latestSavedTitle = saved.name
                latestSavedBody = snapshotBody
                hasSavedSnapshot = true
                loadedForKey = saved.objectFileName()
                // Do NOT overwrite title or body so text typed during the save is preserved.
                _uiState.update {
                  it.copy(
                    isSaving = false,
                    currentObjectIdHex = saved.objectFileName(),
                    savedMetadata = saved,
                    savedTitle = saved.name,
                    savedBody = snapshotBody,
                    statusMessageRes = R.string.note_editor_saved,
                    statusIsError = false,
                  )
                }
                didApply = true
              }
              is VaultOperationResult.Failure -> {
                failureError = result.error
              }
            }
          }
        }
        if (!isStillValid(session, epoch)) {
          return@launch
        }
        if (didApply) {
          onSaved?.invoke()
        } else if (failureError != null) {
          val msgRes = when (failureError) {
            VaultError.FILE_TOO_LARGE -> R.string.note_editor_too_large
            VaultError.VAULT_FULL -> R.string.vault_full_error
            else -> R.string.note_editor_save_error
          }
          _uiState.update {
            it.copy(isSaving = false, statusMessageRes = msgRes, statusIsError = true)
          }
        }
      } finally {
        MemoryWipe.zero(bodyBytes)
      }
    }
  }

  /**
   * Called synchronously by VaultSessionManager's before-lock hook BEFORE session keys are wiped.
   * Serialized with [saveLock] so an in-flight save finishes first and this hook saves any
   * newer edits against the same note ID instead of creating a duplicate entry.
   */
  fun saveDirtyNoteSynchronouslyBeforeLock(
    repository: VaultRepository,
    session: VaultSession,
  ) {
    synchronized(saveLock) {
      val state = _uiState.value
      val refTitle = if (hasSavedSnapshot) latestSavedTitle else state.savedTitle
      val refBody = if (hasSavedSnapshot) latestSavedBody else state.savedBody
      val isActuallyDirty = state.title != refTitle || state.body != refBody
      if (!isActuallyDirty || !state.hasContent || state.loadError || !session.isActive) {
        clearAll()
        return
      }
      val bodyBytes = state.body.toByteArray(Charsets.UTF_8)
      try {
        if (bodyBytes.size <= VaultConstants.MAX_NOTE_BODY_BYTES) {
          val existingId = latestSavedObjectIdHex ?: state.currentObjectIdHex
          val result = repository.saveNote(
            session = session,
            existingObjectIdHex = existingId,
            title = state.title,
            bodyBytes = bodyBytes,
          )
          if (result is VaultOperationResult.Success) {
            latestSavedObjectIdHex = result.value.objectFileName()
            latestSavedTitle = result.value.name
            latestSavedBody = state.body
            hasSavedSnapshot = true
          }
        }
      } finally {
        MemoryWipe.zero(bodyBytes)
        clearAll()
      }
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

  fun clearExportPassphraseInput() {
    _uiState.update {
      it.copy(export = it.export.copy(passphraseInput = "", showPassphrase = false))
    }
  }

  fun clearAll() {
    clearEpoch.incrementAndGet()
    synchronized(saveLock) {
      loadedForKey = null
      exportAuthorizedItemId = null
      latestSavedObjectIdHex = null
      latestSavedTitle = ""
      latestSavedBody = ""
      hasSavedSnapshot = false
      _uiState.value = NoteEditorUiState()
    }
  }

  private fun isStillValid(session: VaultSession, epoch: Int): Boolean =
    session.isActive && clearEpoch.get() == epoch

  override fun onCleared() {
    clearAll()
    super.onCleared()
  }

  private companion object {
    const val NEW_NOTE_KEY = "__new__"
  }
}
