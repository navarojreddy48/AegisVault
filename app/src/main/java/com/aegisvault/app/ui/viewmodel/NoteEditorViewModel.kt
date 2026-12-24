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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class NoteSaveStatus {
  IDLE,
  SAVING,
  SAVED,
  FAILED,
}

data class NoteEditorUiState(
  val isLoading: Boolean = false,
  val isSaving: Boolean = false,
  val autosaveEnabled: Boolean = true,
  val saveStatus: NoteSaveStatus = NoteSaveStatus.IDLE,
  val currentObjectIdHex: String? = null,
  val savedMetadata: VaultItemMetadata? = null,
  val title: String = "",
  val body: String = "",
  val savedTitle: String = "",
  val savedBody: String = "",
  val canRestoreOpenedVersion: Boolean = false,
  val showRestoreVersionDialog: Boolean = false,
  val showEmptyExistingNoteDialog: Boolean = false,
  val showLeaveFailedDialog: Boolean = false,
  val showUnsavedDialog: Boolean = false,
  val loadError: Boolean = false,
  val statusMessageRes: Int? = null,
  val statusIsError: Boolean = false,
  val export: ExportUiState = ExportUiState(),
) {
  val isDirty: Boolean get() = title != savedTitle || body != savedBody
  val hasContent: Boolean get() = title.isNotBlank() || body.isNotBlank()
  val isExistingNote: Boolean get() = currentObjectIdHex != null || savedMetadata != null
}

/**
 * In-memory encrypted note editor with optional autosave.
 *
 * Security invariants:
 * - Never writes plaintext drafts to disk, cache, SharedPreferences, or saved instance state.
 * - Every save uses [VaultRepository.saveNote] with a NEW DEK.
 * - All saves serialize through [saveLock] and never run concurrently.
 * - Never overwrites editor text, disables input fields, or moves cursor during autosave.
 * - Keeps an in-memory snapshot of the version from when an existing note was opened; wiped on
 *   leaving or locking.
 * - Never calls `recordUserInteraction()` from autosave timers or background saves.
 */
class NoteEditorViewModel(
  private val autosaveDebounceMs: Long = DEFAULT_AUTOSAVE_DEBOUNCE_MS,
  private val autosaveMaxIntervalMs: Long = DEFAULT_AUTOSAVE_MAX_INTERVAL_MS,
  private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : ViewModel() {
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

  // In-memory only undo snapshot captured when opening an existing note. Wiped in clearAll().
  private var openedTitle: String? = null
  private var openedBody: String? = null

  // Autosave scheduling state (never touches recordUserInteraction).
  private var debounceJob: Job? = null
  private var maxIntervalJob: Job? = null
  private var activeSaveJob: Job? = null
  private var pendingSaveAfterCurrent: Boolean = false
  private var pendingAllowEmptySave: Boolean = false
  private var pendingOnSavedCallbacks: MutableList<() -> Unit> = mutableListOf()
  private var pendingOnFailedCallback: (() -> Unit)? = null
  private var dirtySinceElapsedMs: Long? = null
  private var activeSaveRepo: VaultRepository? = null
  private var activeSaveSession: VaultSession? = null

  fun setAutosaveEnabled(enabled: Boolean) {
    _uiState.update { it.copy(autosaveEnabled = enabled) }
    if (!enabled) {
      cancelAutosaveTimers()
    }
  }

  fun openNewNote() {
    if (loadedForKey == NEW_NOTE_KEY) return
    val autosave = _uiState.value.autosaveEnabled
    clearEpoch.incrementAndGet()
    cancelAutosaveTimers()
    synchronized(saveLock) {
      loadedForKey = NEW_NOTE_KEY
      exportAuthorizedItemId = null
      latestSavedObjectIdHex = null
      latestSavedTitle = ""
      latestSavedBody = ""
      hasSavedSnapshot = false
      openedTitle = null
      openedBody = null
      pendingSaveAfterCurrent = false
      pendingAllowEmptySave = false
      dirtySinceElapsedMs = null
      pendingOnSavedCallbacks.clear()
      pendingOnFailedCallback = null
      _uiState.value = NoteEditorUiState(autosaveEnabled = autosave)
    }
  }

  fun loadExistingNote(
    repository: VaultRepository,
    session: VaultSession,
    objectIdHex: String,
  ) {
    if (loadedForKey == objectIdHex && !_uiState.value.loadError) return
    val autosave = _uiState.value.autosaveEnabled
    val epoch = clearEpoch.incrementAndGet()
    cancelAutosaveTimers()
    loadedForKey = objectIdHex
    exportAuthorizedItemId = null
    activeSaveRepo = repository
    activeSaveSession = session
    _uiState.value = NoteEditorUiState(
      isLoading = true,
      autosaveEnabled = autosave,
      currentObjectIdHex = objectIdHex,
    )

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
              openedTitle = item.name
              openedBody = text
              pendingSaveAfterCurrent = false
              pendingAllowEmptySave = false
              dirtySinceElapsedMs = null
              _uiState.value = NoteEditorUiState(
                isLoading = false,
                autosaveEnabled = autosave,
                currentObjectIdHex = item.objectFileName(),
                savedMetadata = item,
                title = item.name,
                body = text,
                savedTitle = item.name,
                savedBody = text,
                canRestoreOpenedVersion = false,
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

  fun updateTitle(
    value: String,
    repository: VaultRepository? = null,
    session: VaultSession? = null,
  ) {
    val changed = value != _uiState.value.title
    _uiState.update {
      it.copy(
        title = value,
        statusMessageRes = null,
        statusIsError = false,
        saveStatus = if (changed && it.saveStatus == NoteSaveStatus.SAVED) NoteSaveStatus.IDLE else it.saveStatus,
        canRestoreOpenedVersion = computeCanRestore(value, it.body),
      )
    }
    if (changed) {
      onEditorTextChanged(repository, session)
    }
  }

  fun updateBody(
    value: String,
    repository: VaultRepository? = null,
    session: VaultSession? = null,
  ) {
    val changed = value != _uiState.value.body
    _uiState.update {
      it.copy(
        body = value,
        statusMessageRes = null,
        statusIsError = false,
        saveStatus = if (changed && it.saveStatus == NoteSaveStatus.SAVED) NoteSaveStatus.IDLE else it.saveStatus,
        canRestoreOpenedVersion = computeCanRestore(it.title, value),
      )
    }
    if (changed) {
      onEditorTextChanged(repository, session)
    }
  }

  fun retryAutosave(repository: VaultRepository, session: VaultSession) {
    if (!session.isActive) return
    activeSaveRepo = repository
    activeSaveSession = session
    val state = _uiState.value
    if (!state.isDirty || state.loadError) return
    if (!state.hasContent) return // Never autosave an empty version.
    triggerSerializedSave(repository, session, allowEmpty = false)
  }

  private fun onEditorTextChanged(repository: VaultRepository?, session: VaultSession?) {
    if (repository != null) activeSaveRepo = repository
    if (session != null) activeSaveSession = session
    val repo = activeSaveRepo
    val sess = activeSaveSession
    val state = _uiState.value
    if (!state.autosaveEnabled || repo == null || sess == null || !sess.isActive || state.loadError) {
      return
    }

    val isDirty = isActuallyDirtyLockedOrUnlocked()
    if (!isDirty) {
      cancelAutosaveTimers()
      dirtySinceElapsedMs = null
      return
    }

    // Do not create a new note or overwrite an existing note with an empty version via autosave.
    if (!state.hasContent) {
      cancelAutosaveTimers()
      return
    }

    // Track continuous typing start for the 15-second max-interval cap.
    if (dirtySinceElapsedMs == null) {
      dirtySinceElapsedMs = clockMs()
    }

    // Restart 2-second debounce after each keystroke.
    debounceJob?.cancel()
    val epoch = clearEpoch.get()
    debounceJob = viewModelScope.launch {
      delay(autosaveDebounceMs)
      if (!isStillValid(sess, epoch)) return@launch
      fireScheduledAutosave(repo, sess)
    }

    // Start 15-second max-interval timer if not already running.
    if (maxIntervalJob == null || maxIntervalJob?.isActive != true) {
      val startedAt = dirtySinceElapsedMs ?: clockMs()
      val remaining = (autosaveMaxIntervalMs - (clockMs() - startedAt)).coerceAtLeast(0L)
      maxIntervalJob = viewModelScope.launch {
        delay(remaining)
        maxIntervalJob = null
        if (!isStillValid(sess, epoch)) return@launch
        fireScheduledAutosave(repo, sess)
      }
    }
  }

  private fun fireScheduledAutosave(repository: VaultRepository, session: VaultSession) {
    val state = _uiState.value
    if (!state.autosaveEnabled || state.loadError || !session.isActive) return
    if (!state.hasContent) return
    if (!isActuallyDirtyLockedOrUnlocked()) {
      dirtySinceElapsedMs = null
      return
    }
    triggerSerializedSave(repository, session, allowEmpty = false)
  }

  fun saveNote(
    repository: VaultRepository,
    session: VaultSession,
    allowEmpty: Boolean = false,
    onFailed: (() -> Unit)? = null,
    onSaved: (() -> Unit)? = null,
  ) {
    activeSaveRepo = repository
    activeSaveSession = session
    if (!session.isActive) {
      onFailed?.invoke()
      return
    }
    val state = _uiState.value
    if (!allowEmpty && !state.hasContent && !state.isExistingNote) {
      onSaved?.invoke()
      return
    }
    cancelAutosaveTimers()
    _uiState.update { it.copy(showUnsavedDialog = false, showLeaveFailedDialog = false) }
    triggerSerializedSave(repository, session, allowEmpty = allowEmpty, onSaved = onSaved, onFailed = onFailed)
  }

  private fun triggerSerializedSave(
    repository: VaultRepository,
    session: VaultSession,
    allowEmpty: Boolean,
    onSaved: (() -> Unit)? = null,
    onFailed: (() -> Unit)? = null,
  ) {
    if (!session.isActive) {
      onFailed?.invoke()
      return
    }

    val shouldLaunch: Boolean
    synchronized(saveLock) {
      if (onSaved != null) pendingOnSavedCallbacks.add(onSaved)
      if (onFailed != null) pendingOnFailedCallback = onFailed
      if (allowEmpty) pendingAllowEmptySave = true
      if (activeSaveJob?.isActive == true) {
        // Never run two saves at once; flag that we need another save after the current finishes.
        pendingSaveAfterCurrent = true
        return
      }
      shouldLaunch = true
    }

    if (!shouldLaunch) return
    val epoch = clearEpoch.get()
    val job = viewModelScope.launch {
      try {
        while (true) {
          val stateSnapshot = _uiState.value
          val useAllowEmpty: Boolean
          synchronized(saveLock) {
            useAllowEmpty = pendingAllowEmptySave
            pendingSaveAfterCurrent = false
            pendingAllowEmptySave = false
          }

          if (!isStillValid(session, epoch)) {
            drainFailedCallbacks()
            return@launch
          }

          val refTitle = if (hasSavedSnapshot) latestSavedTitle else stateSnapshot.savedTitle
          val refBody = if (hasSavedSnapshot) latestSavedBody else stateSnapshot.savedBody
          val dirty = stateSnapshot.title != refTitle || stateSnapshot.body != refBody
          if (!dirty || (!useAllowEmpty && !stateSnapshot.hasContent)) {
            dirtySinceElapsedMs = null
            _uiState.update { it.copy(isSaving = false) }
            drainSavedCallbacks()
            return@launch
          }

          val bodyBytes = stateSnapshot.body.toByteArray(Charsets.UTF_8)
          if (bodyBytes.size > VaultConstants.MAX_NOTE_BODY_BYTES) {
            MemoryWipe.zero(bodyBytes)
            _uiState.update {
              it.copy(
                isSaving = false,
                saveStatus = NoteSaveStatus.FAILED,
                statusMessageRes = R.string.note_editor_too_large,
                statusIsError = true,
              )
            }
            drainFailedCallbacks()
            return@launch
          }

          val snapshotTitle = stateSnapshot.title
          val snapshotBody = stateSnapshot.body
          _uiState.update {
            it.copy(
              isSaving = true,
              saveStatus = NoteSaveStatus.SAVING,
              statusMessageRes = null,
              statusIsError = false,
            )
          }

          var failureError: VaultError? = null
          try {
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
                    // Do NOT overwrite title or body so text typed during save is preserved.
                    val nowState = _uiState.value
                    val stillDirty = nowState.title != saved.name || nowState.body != snapshotBody
                    if (stillDirty) {
                      pendingSaveAfterCurrent = true
                    } else {
                      dirtySinceElapsedMs = null
                    }
                    _uiState.update {
                      it.copy(
                        isSaving = stillDirty && pendingSaveAfterCurrent,
                        currentObjectIdHex = saved.objectFileName(),
                        savedMetadata = saved,
                        savedTitle = saved.name,
                        savedBody = snapshotBody,
                        saveStatus = if (stillDirty) NoteSaveStatus.SAVING else NoteSaveStatus.SAVED,
                        statusMessageRes = null,
                        statusIsError = false,
                      )
                    }
                  }
                  is VaultOperationResult.Failure -> {
                    failureError = result.error
                  }
                }
              }
            }
          } finally {
            MemoryWipe.zero(bodyBytes)
          }

          if (!isStillValid(session, epoch)) {
            drainFailedCallbacks()
            return@launch
          }

          if (failureError != null) {
            val msgRes = when (failureError) {
              VaultError.FILE_TOO_LARGE -> R.string.note_editor_too_large
              VaultError.VAULT_FULL -> R.string.vault_full_error
              else -> R.string.note_editor_save_error
            }
            // Keep all text in the editor and NEVER show "Saved" on failure.
            synchronized(saveLock) {
              pendingSaveAfterCurrent = false
            }
            _uiState.update {
              it.copy(
                isSaving = false,
                saveStatus = NoteSaveStatus.FAILED,
                statusMessageRes = msgRes,
                statusIsError = true,
              )
            }
            drainFailedCallbacks()
            return@launch
          }

          val runAgain = synchronized(saveLock) {
            val cur = _uiState.value
            pendingSaveAfterCurrent && (cur.title != latestSavedTitle || cur.body != latestSavedBody) &&
              (cur.hasContent || pendingAllowEmptySave)
          }
          if (!runAgain) {
            _uiState.update {
              it.copy(
                isSaving = false,
                saveStatus = if (it.isDirty) it.saveStatus else NoteSaveStatus.SAVED,
              )
            }
            drainSavedCallbacks()
            return@launch
          }
        }
      } finally {
        synchronized(saveLock) {
          activeSaveJob = null
        }
      }
    }
    synchronized(saveLock) {
      activeSaveJob = job
    }
  }

  private fun drainSavedCallbacks() {
    val callbacks = synchronized(saveLock) {
      val list = pendingOnSavedCallbacks.toList()
      pendingOnSavedCallbacks.clear()
      pendingOnFailedCallback = null
      list
    }
    callbacks.forEach { it.invoke() }
  }

  private fun drainFailedCallbacks() {
    val cb = synchronized(saveLock) {
      val fail = pendingOnFailedCallback
      pendingOnSavedCallbacks.clear()
      pendingOnFailedCallback = null
      fail
    }
    cb?.invoke()
  }

  /**
   * Called synchronously by VaultSessionManager's before-lock hook BEFORE session keys are wiped.
   * Serialized with [saveLock] so an in-flight save finishes first and this hook saves any
   * newer edits against the same note ID instead of creating a duplicate entry.
   * Never saves an empty version. Never calls recordUserInteraction().
   */
  fun saveDirtyNoteSynchronouslyBeforeLock(
    repository: VaultRepository,
    session: VaultSession,
  ) {
    cancelAutosaveTimers()
    synchronized(saveLock) {
      val state = _uiState.value
      val refTitle = if (hasSavedSnapshot) latestSavedTitle else state.savedTitle
      val refBody = if (hasSavedSnapshot) latestSavedBody else state.savedBody
      val isActuallyDirty = state.title != refTitle || state.body != refBody
      if (!isActuallyDirty || !state.hasContent || state.loadError || !session.isActive) {
        clearAllLocked()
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
        clearAllLocked()
      }
    }
  }

  /**
   * Handles Back press for both autosave-on and autosave-off modes.
   */
  fun requestBack(
    repository: VaultRepository? = null,
    session: VaultSession? = null,
    onConfirmLeave: () -> Unit,
  ) {
    val state = _uiState.value
    if (state.loadError || state.isLoading) {
      clearAll()
      onConfirmLeave()
      return
    }

    // Existing note whose text was completely deleted: always ask before leaving.
    if (state.isExistingNote && !state.hasContent) {
      cancelAutosaveTimers()
      _uiState.update { it.copy(showEmptyExistingNoteDialog = true) }
      return
    }

    // Brand-new empty note: never create anything, just leave.
    if (!state.isExistingNote && !state.hasContent) {
      clearAll()
      onConfirmLeave()
      return
    }

    if (!state.isDirty) {
      clearAll()
      onConfirmLeave()
      return
    }

    if (state.autosaveEnabled) {
      val repo = repository ?: activeSaveRepo
      val sess = session ?: activeSaveSession
      if (repo != null && sess != null && sess.isActive) {
        saveNote(
          repository = repo,
          session = sess,
          allowEmpty = false,
          onSaved = {
            clearAll()
            onConfirmLeave()
          },
          onFailed = {
            _uiState.update { it.copy(showLeaveFailedDialog = true) }
          },
        )
      } else {
        _uiState.update { it.copy(showLeaveFailedDialog = true) }
      }
    } else {
      _uiState.update { it.copy(showUnsavedDialog = true) }
    }
  }

  fun dismissEmptyExistingNoteDialog() {
    _uiState.update { it.copy(showEmptyExistingNoteDialog = false) }
  }

  fun keepPreviousVersionAndLeave(onLeave: () -> Unit) {
    _uiState.update { it.copy(showEmptyExistingNoteDialog = false) }
    clearAll()
    onLeave()
  }

  fun saveEmptyNoteAndLeave(
    repository: VaultRepository,
    session: VaultSession,
    onLeave: () -> Unit,
  ) {
    _uiState.update { it.copy(showEmptyExistingNoteDialog = false) }
    saveNote(
      repository = repository,
      session = session,
      allowEmpty = true,
      onSaved = {
        clearAll()
        onLeave()
      },
      onFailed = {
        _uiState.update { it.copy(showLeaveFailedDialog = true) }
      },
    )
  }

  fun deleteNoteAndLeave(
    repository: VaultRepository,
    session: VaultSession,
    onLeave: () -> Unit,
  ) {
    val itemId = latestSavedObjectIdHex ?: _uiState.value.currentObjectIdHex ?: run {
      clearAll()
      onLeave()
      return
    }
    cancelAutosaveTimers()
    _uiState.update { it.copy(showEmptyExistingNoteDialog = false, isSaving = true) }
    viewModelScope.launch {
      when (repository.deleteItemAsync(session, itemId)) {
        is VaultOperationResult.Success -> {
          clearAll()
          onLeave()
        }
        is VaultOperationResult.Failure -> {
          _uiState.update {
            it.copy(
              isSaving = false,
              saveStatus = NoteSaveStatus.FAILED,
              statusMessageRes = R.string.note_editor_save_error,
              statusIsError = true,
            )
          }
        }
      }
    }
  }

  fun dismissLeaveFailedDialog() {
    _uiState.update { it.copy(showLeaveFailedDialog = false) }
  }

  fun retrySaveAndLeave(
    repository: VaultRepository,
    session: VaultSession,
    onLeave: () -> Unit,
  ) {
    _uiState.update { it.copy(showLeaveFailedDialog = false) }
    saveNote(
      repository = repository,
      session = session,
      allowEmpty = _uiState.value.isExistingNote && !_uiState.value.hasContent,
      onSaved = {
        clearAll()
        onLeave()
      },
      onFailed = {
        _uiState.update { it.copy(showLeaveFailedDialog = true) }
      },
    )
  }

  fun requestRestoreOpenedVersion() {
    if (openedTitle == null && openedBody == null) return
    _uiState.update { it.copy(showRestoreVersionDialog = true) }
  }

  fun dismissRestoreVersionDialog() {
    _uiState.update { it.copy(showRestoreVersionDialog = false) }
  }

  fun confirmRestoreOpenedVersion(
    repository: VaultRepository? = null,
    session: VaultSession? = null,
  ) {
    val prevTitle = openedTitle ?: return
    val prevBody = openedBody ?: return
    _uiState.update {
      it.copy(
        title = prevTitle,
        body = prevBody,
        showRestoreVersionDialog = false,
        canRestoreOpenedVersion = false,
        statusMessageRes = null,
        statusIsError = false,
        saveStatus = NoteSaveStatus.IDLE,
      )
    }
    onEditorTextChanged(repository, session)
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
    cancelAutosaveTimers()
    synchronized(saveLock) {
      clearAllLocked()
    }
  }

  private fun clearAllLocked() {
    val autosave = _uiState.value.autosaveEnabled
    loadedForKey = null
    exportAuthorizedItemId = null
    latestSavedObjectIdHex = null
    latestSavedTitle = ""
    latestSavedBody = ""
    hasSavedSnapshot = false
    openedTitle = null
    openedBody = null
    pendingSaveAfterCurrent = false
    pendingAllowEmptySave = false
    dirtySinceElapsedMs = null
    activeSaveRepo = null
    activeSaveSession = null
    pendingOnSavedCallbacks.clear()
    pendingOnFailedCallback = null
    _uiState.value = NoteEditorUiState(autosaveEnabled = autosave)
  }

  private fun cancelAutosaveTimers() {
    debounceJob?.cancel()
    debounceJob = null
    maxIntervalJob?.cancel()
    maxIntervalJob = null
  }

  private fun isActuallyDirtyLockedOrUnlocked(): Boolean {
    val state = _uiState.value
    val refTitle = if (hasSavedSnapshot) latestSavedTitle else state.savedTitle
    val refBody = if (hasSavedSnapshot) latestSavedBody else state.savedBody
    return state.title != refTitle || state.body != refBody
  }

  private fun computeCanRestore(title: String, body: String): Boolean {
    val origTitle = openedTitle ?: return false
    val origBody = openedBody ?: return false
    return title != origTitle || body != origBody
  }

  private fun isStillValid(session: VaultSession, epoch: Int): Boolean =
    session.isActive && clearEpoch.get() == epoch

  override fun onCleared() {
    clearAll()
    super.onCleared()
  }

  companion object {
    const val DEFAULT_AUTOSAVE_DEBOUNCE_MS = 2_000L
    const val DEFAULT_AUTOSAVE_MAX_INTERVAL_MS = 15_000L
    private const val NEW_NOTE_KEY = "__new__"
  }
}
