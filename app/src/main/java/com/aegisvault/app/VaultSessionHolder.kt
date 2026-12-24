package com.aegisvault.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.vault.AppPreferences
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSessionManager
import java.io.File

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

  // Held strictly in process memory across configuration changes; never persisted.
  @Volatile
  var selectedViewerItemId: String? = null

  @Volatile
  var selectedNoteItemId: String? = null

  @Volatile
  var pendingExportTargetName: String? = null

  fun clearInMemorySelection() {
    selectedViewerItemId = null
    selectedNoteItemId = null
    pendingExportTargetName = null
  }

  override fun onCleared() {
    clearInMemorySelection()
    sessionManager.lock()
    super.onCleared()
  }
}
