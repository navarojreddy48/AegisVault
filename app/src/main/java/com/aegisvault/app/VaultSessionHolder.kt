package com.aegisvault.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.share.ShareGrantStore
import com.aegisvault.app.vault.AppPreferences
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultRegistry
import com.aegisvault.app.vault.VaultRegistrySnapshot
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSessionManager
import com.aegisvault.app.vault.VaultSlot
import com.aegisvault.app.vault.VaultSlotInfo
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class ExportTarget {
  VIEWER,
  NOTE_EDITOR,
}

/**
 * Retained across configuration changes (rotation, dark mode, font scale) so the [VaultRegistry],
 * [VaultSessionManager], per-vault wrong-passphrase backoff trackers, and in-memory selection
 * survive recreation.
 *
 * Nothing stored here is ever written to SavedStateHandle or SharedPreferences.
 * Process death always starts locked and re-reads vault headers from disk off the main thread.
 * Calling [onCleared] when the activity finishes permanently locks and wipes session keys.
 */
class VaultSessionHolder(application: Application) : AndroidViewModel(application) {
  val vaultRegistry = VaultRegistry(application.filesDir)
  val sessionManager = VaultSessionManager(scope = viewModelScope)
  val appPreferences = AppPreferences(application)

  private val _registrySnapshot = MutableStateFlow(VaultRegistrySnapshot())
  val registrySnapshot: StateFlow<VaultRegistrySnapshot> = _registrySnapshot.asStateFlow()

  private val _selectedVaultSlot = MutableStateFlow<VaultSlot?>(null)
  val selectedVaultSlot: StateFlow<VaultSlot?> = _selectedVaultSlot.asStateFlow()

  private val backoffLock = Any()
  private val backoffTrackers = mutableMapOf<VaultSlot, UnlockBackoffTracker>()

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

  @Volatile
  var pendingExportSession: VaultSession? = null

  @Volatile
  var pendingExportRepository: VaultRepository? = null

  // Tracks the slot where an export/import/backup picker was started so stale results cannot leak.
  @Volatile
  var pendingNoteEditorRepository: VaultRepository? = null

  @Volatile
  var pendingNoteEditorSession: VaultSession? = null

  // Intended post-lock route recorded only for explicit manual lock actions (never persisted).
  // Automatic locks always discard this and route to the vault's Unlock screen.
  @Volatile
  var pendingPostLockRoute: String? = null

  fun consumePendingPostLockRoute(): String? {
    val route = pendingPostLockRoute
    pendingPostLockRoute = null
    return route
  }

  fun clearPendingPostLockRoute() {
    pendingPostLockRoute = null
  }

  @Volatile
  var onNonRotationStopPauseVideo: (() -> Unit)? = null

  fun notifyNonRotationStop() {
    onNonRotationStopPauseVideo?.invoke()
  }

  init {
    sessionManager.setOnVaultUnlockedHook {
      ShareGrantStore.endGrant(getApplication())
    }
    val filesDir = application.filesDir
    viewModelScope.launch(Dispatchers.IO) {
      if (!restoreInProgressFlag.get()) {
        VaultBackupManager().cleanupAbandonedStagingDirs(filesDir)
      }
      val snap = vaultRegistry.snapshot()
      _registrySnapshot.value = snap
      // If exactly one vault exists on disk at startup, pre-select it strictly in memory.
      if (_selectedVaultSlot.value == null && snap.existingVaults.size == 1) {
        _selectedVaultSlot.value = snap.existingVaults.first().slot
      }
    }
  }

  fun refreshRegistrySnapshot() {
    viewModelScope.launch(Dispatchers.IO) {
      val snap = vaultRegistry.snapshot()
      _registrySnapshot.value = snap
      val currentSlot = _selectedVaultSlot.value
      if (currentSlot != null && snap.infoFor(currentSlot) !is VaultSlotInfo.Valid &&
        snap.infoFor(currentSlot) !is VaultSlotInfo.Damaged
      ) {
        _selectedVaultSlot.value = snap.existingVaults.singleOrNull()?.slot
      } else if (currentSlot == null && snap.existingVaults.size == 1) {
        _selectedVaultSlot.value = snap.existingVaults.first().slot
      }
    }
  }

  fun selectVaultSlot(slot: VaultSlot?) {
    _selectedVaultSlot.value = slot
  }

  fun selectedRepository(): VaultRepository? =
    _selectedVaultSlot.value?.let { vaultRegistry.repositoryFor(it) }

  fun backoffTrackerFor(slot: VaultSlot): UnlockBackoffTracker = synchronized(backoffLock) {
    backoffTrackers.getOrPut(slot) {
      UnlockBackoffTracker { System.nanoTime() / 1_000_000L }
    }
  }

  fun setRestoreInProgress(active: Boolean) {
    restoreInProgressFlag.set(active)
  }

  fun isRestoreInProgress(): Boolean = restoreInProgressFlag.get()

  fun beginNoteEditingSession(
    existingObjectId: String?,
    repository: VaultRepository? = null,
    session: VaultSession? = null,
  ): String {
    val sessionId = "note-session-${noteSessionSeq.getAndIncrement()}"
    selectedNoteItemId = existingObjectId
    activeNoteEditingSessionId = sessionId
    pendingNoteEditorRepository = repository
    pendingNoteEditorSession = session
    return sessionId
  }

  fun clearNoteEditingSession() {
    selectedNoteItemId = null
    activeNoteEditingSessionId = null
    pendingNoteEditorRepository = null
    pendingNoteEditorSession = null
  }

  fun clearInMemorySelection() {
    selectedViewerItemId = null
    selectedNoteItemId = null
    activeNoteEditingSessionId = null
    pendingExportTarget = null
    pendingExportSession = null
    pendingExportRepository = null
    pendingNoteEditorRepository = null
    pendingNoteEditorSession = null
  }

  override fun onCleared() {
    clearPendingPostLockRoute()
    clearInMemorySelection()
    sessionManager.lock()
    super.onCleared()
  }
}
