package com.aegisvault.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.vault.AppPreferences
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSessionManager
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

enum class ExportTarget {
  VIEWER,
  NOTE_EDITOR,
}

/**
 * Retained across configuration changes (rotation, dark mode, font scale) so a single
 * [VaultRepository], [VaultSessionManager], and in-memory selection survive recreation.
 *
 * Nothing stored here is ever written to SavedStateHandle or disk. Process death starts locked.
 * Calling [onCleared] when the activity finishes permanently locks and wipes session keys.
 */
class VaultSessionHolder(application: Application) : AndroidViewModel(application) {
  val vaultRepository = VaultRepository(File(application.filesDir, VaultConstants.VAULT_DIR_NAME))
  val sessionManager = VaultSessionManager(scope = viewModelScope)
  val appPreferences = AppPreferences(application)

  private val noteSessionSeq = AtomicLong(1L)
  private val restoreInProgressFlag = AtomicBoolean(false)

  // Held strictly in process memory across configuration changes; never persisted.
  @Volatile
  var selectedViewerItemId: String? = null

  @Volatile
  var selectedNoteItemId: String? = null

  @Volatile
  var activeNoteEditingSessionId: String? = null

  @Volatile
  var pendingExportTarget: ExportTarget? = null

  init {
    val filesDir = application.filesDir
    viewModelScope.launch(Dispatchers.IO) {
      if (!restoreInProgressFlag.get()) {
        VaultBackupManager().cleanupAbandonedStagingDirs(filesDir)
      }
    }
  }

  fun setRestoreInProgress(active: Boolean) {
    restoreInProgressFlag.set(active)
  }

  fun isRestoreInProgress(): Boolean = restoreInProgressFlag.get()

  fun beginNoteEditingSession(existingObjectId: String?): String {
    val sessionId = "note-session-${noteSessionSeq.getAndIncrement()}"
    selectedNoteItemId = existingObjectId
    activeNoteEditingSessionId = sessionId
    return sessionId
  }

  fun clearNoteEditingSession() {
    selectedNoteItemId = null
    activeNoteEditingSessionId = null
  }

  fun clearInMemorySelection() {
    selectedViewerItemId = null
    selectedNoteItemId = null
    activeNoteEditingSessionId = null
    pendingExportTarget = null
  }

  override fun onCleared() {
    clearInMemorySelection()
    sessionManager.lock()
    super.onCleared()
  }
}
