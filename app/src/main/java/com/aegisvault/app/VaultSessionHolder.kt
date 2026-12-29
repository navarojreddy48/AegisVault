package com.aegisvault.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.share.ShareGrantStore
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.vault.HiddenFortressStore
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.withFortressHidden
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
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Content sent by another app. [uris] are always `content://` addresses of other apps. */
data class IncomingShare(
  val uris: List<Uri>,
  val text: String?,
  val title: String?,
)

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
  val appPreferences = AppPreferences(application).also {
    sessionManager.setAutoLockTimeout(it.autoLockTimeout())
  }

  private val _registrySnapshot = MutableStateFlow(VaultRegistrySnapshot())
  val registrySnapshot: StateFlow<VaultRegistrySnapshot> = _registrySnapshot.asStateFlow()

  private val hiddenFortressStore = HiddenFortressStore(application.filesDir)
  private val visibilityLock = Any()
  private var fullSnapshot = VaultRegistrySnapshot()
  private var fortressHidingEnabled = false
  // Memory only. Process death or any ordinary lock hides Fortress again.
  private var fortressRevealed = false

  private val _isFortressHidingEnabled = MutableStateFlow(false)
  val isFortressHidingEnabled: StateFlow<Boolean> = _isFortressHidingEnabled.asStateFlow()

  // Files another app sent with "Share to AegisVault". Memory only, saved after the user confirms.
  // Dropped after INCOMING_SHARE_LIMIT_MS or when the screen turns off, so it cannot wait unlocked.
  private val _incomingShare = MutableStateFlow<IncomingShare?>(null)
  val incomingShare: StateFlow<IncomingShare?> = _incomingShare.asStateFlow()

  // True until the user has been told that shared content was dropped.
  private val _incomingShareDropped = MutableStateFlow(false)
  val incomingShareDropped: StateFlow<Boolean> = _incomingShareDropped.asStateFlow()
  private var incomingShareTimer: Job? = null

  fun offerIncomingShare(share: IncomingShare) {
    clearIncomingShare()
    _incomingShareDropped.value = false
    _incomingShare.value = share
    incomingShareTimer = viewModelScope.launch {
      delay(INCOMING_SHARE_LIMIT_MS)
      dropIncomingShare()
    }
  }

  fun clearIncomingShare() {
    incomingShareTimer?.cancel()
    incomingShareTimer = null
    _incomingShare.value = null
  }

  /** Forgets unsaved shared content and lets the screen tell the user. */
  fun dropIncomingShare() {
    if (_incomingShare.value == null) return
    _incomingShareDropped.value = true
    clearIncomingShare()
  }

  fun onIncomingShareDropShown() {
    _incomingShareDropped.value = false
  }

  private val _selectedVaultSlot = MutableStateFlow<VaultSlot?>(null)
  val selectedVaultSlot: StateFlow<VaultSlot?> = _selectedVaultSlot.asStateFlow()

  private val backoffLock = Any()
  private val backoffTrackers = mutableMapOf<VaultSlot, UnlockBackoffTracker>()

  private val noteSessionSeq = AtomicLong(1L)
  private val restoreInProgressFlag = AtomicBoolean(false)

  // Held strictly in process memory across configuration changes; never persisted.
  @Volatile
  var selectedViewerItemId: String? = null

  /** True while someone else is shown one item. Only locking the vault ends it. */
  var isShowingOneItem by mutableStateOf(false)

  /** The photos around the open one, in the order the list showed them, for swiping. Memory only. */
  @Volatile
  var viewerPhotoIds: List<String> = emptyList()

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
    viewModelScope.launch {
      sessionManager.backgroundEvents.collect { concealFortress() }
    }
    val filesDir = application.filesDir
    viewModelScope.launch(Dispatchers.IO) {
      if (!restoreInProgressFlag.get()) {
        VaultBackupManager().cleanupAbandonedStagingDirs(filesDir)
      }
      val snap = readVisibleSnapshot()
      // If exactly one vault exists on disk at startup, pre-select it strictly in memory.
      if (_selectedVaultSlot.value == null && snap.existingVaults.size == 1) {
        _selectedVaultSlot.value = snap.existingVaults.first().slot
      }
    }
  }

  fun refreshRegistrySnapshot() {
    viewModelScope.launch(Dispatchers.IO) {
      val snap = readVisibleSnapshot()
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

  private fun readVisibleSnapshot(): VaultRegistrySnapshot {
    val full = vaultRegistry.snapshot()
    val hiding = hiddenFortressStore.isEnabled()
    return synchronized(visibilityLock) {
      fullSnapshot = full
      fortressHidingEnabled = hiding
      publishVisibleSnapshotLocked()
    }
  }

  private fun publishVisibleSnapshotLocked(): VaultRegistrySnapshot {
    val visible = if (fortressHidingEnabled && !fortressRevealed) fullSnapshot.withFortressHidden() else fullSnapshot
    _isFortressHidingEnabled.value = fortressHidingEnabled
    _registrySnapshot.value = visible
    return visible
  }

  /** True while Fortress exists but the app must not show it. */
  fun isFortressConcealed(): Boolean = synchronized(visibilityLock) {
    fortressHidingEnabled && !fortressRevealed &&
      fullSnapshot.hasStandardVault() && fullSnapshot.hasFortressVault()
  }

  /** Shows Fortress until the next ordinary lock, and selects it. */
  fun revealFortress() {
    synchronized(visibilityLock) {
      fortressRevealed = true
      publishVisibleSnapshotLocked()
      fullSnapshot.validVaults.firstOrNull { it.securityMode == SecurityMode.HARDWARE_BOUND }
        ?.let { _selectedVaultSlot.value = it.slot }
    }
  }

  fun concealFortress() {
    synchronized(visibilityLock) {
      fortressRevealed = false
      val visible = publishVisibleSnapshotLocked()
      val selected = _selectedVaultSlot.value
      if (selected != null && visible.isLoaded && visible.infoFor(selected) == null) {
        _selectedVaultSlot.value = visible.existingVaults.singleOrNull()?.slot
      }
    }
  }

  /** Off the main thread only. */
  fun fortressPinMatches(pin: CharArray): Boolean = isFortressConcealed() && hiddenFortressStore.matches(pin)

  /** Lets the Fortress recovery code show a hidden Fortress when its 4-digit code was forgotten. */
  fun fortressRecoveryCodeMatches(code: CharArray): Boolean {
    if (!isFortressConcealed()) return false
    val slot = synchronized(visibilityLock) {
      fullSnapshot.validVaults.firstOrNull { it.securityMode == SecurityMode.HARDWARE_BOUND }?.slot
    } ?: return false
    return when (val res = vaultRegistry.repositoryFor(slot).unlockWithRecoveryCode(code)) {
      is VaultOperationResult.Success -> {
        res.value.lock()
        true
      }
      is VaultOperationResult.Failure -> false
    }
  }

  /** Off the main thread only. Fortress stays visible until the next ordinary lock. */
  fun setFortressHiding(pin: CharArray?): Boolean {
    val saved = try {
      if (pin != null) {
        hiddenFortressStore.enable(pin)
        true
      } else {
        hiddenFortressStore.disable()
      }
    } catch (_: java.io.IOException) {
      false
    }
    if (saved) {
      synchronized(visibilityLock) { fortressRevealed = true }
      readVisibleSnapshot()
    }
    return saved
  }

  fun selectVaultSlot(slot: VaultSlot?) {
    _selectedVaultSlot.value = slot
  }

  fun selectedRepository(): VaultRepository? =
    _selectedVaultSlot.value?.let { vaultRegistry.repositoryFor(it) }

  fun backoffTrackerFor(slot: VaultSlot): UnlockBackoffTracker = synchronized(backoffLock) {
    backoffTrackers.getOrPut(slot) {
      UnlockBackoffTracker(storeFile = File(getApplication<Application>().filesDir, "wrong_attempts_${slot.dirName}")) {
        System.nanoTime() / 1_000_000L
      }
    }
  }

  fun backoffTrackerFor(repository: VaultRepository): UnlockBackoffTracker =
    backoffTrackerFor(requireNotNull(VaultSlot.fromDirName(repository.slotId)))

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
    isShowingOneItem = false
    selectedViewerItemId = null
    viewerPhotoIds = emptyList()
    selectedNoteItemId = null
    activeNoteEditingSessionId = null
    pendingExportTarget = null
    pendingExportSession = null
    pendingExportRepository = null
    pendingNoteEditorRepository = null
    pendingNoteEditorSession = null
  }

  override fun onCleared() {
    clearIncomingShare()
    clearPendingPostLockRoute()
    clearInMemorySelection()
    sessionManager.lock()
    super.onCleared()
  }

  companion object {
    const val INCOMING_SHARE_LIMIT_MS = 5 * 60 * 1_000L
  }
}
