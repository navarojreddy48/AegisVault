package com.aegisvault.app.vault

import kotlinx.coroutines.isActive
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SystemPickerKind {
  NONE,
  IMPORT,
  EXPORT,
  BACKUP,
}

data class SessionBinding(
  val session: VaultSession,
  val repository: VaultRepository,
)

data class PickerReturnResult(
  val session: VaultSession?,
  val repository: VaultRepository?,
  val expired: Boolean,
  val stillMatchesActiveSession: Boolean,
)

data class VaultSessionState(
  val isUnlocked: Boolean = false,
  val activeVaultSlotId: String? = null,
  val activeVaultSecurityMode: com.aegisvault.app.crypto.SecurityMode? = null,
  val requireNewPassphrase: Boolean = false,
  val recoveryWithoutPassphraseNotice: Boolean = false,
  val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.DEFAULT,
  val isPickerExceptionActive: Boolean = false,
  val importLockedWhilePickerOpen: Boolean = false,
  val exportLockedWhilePickerOpen: Boolean = false,
  val lastLockWasManual: Boolean = false,
  /** Seconds until auto-lock, only while the warning should be on screen. */
  val autoLockSecondsLeft: Int? = null,
)

/**
 * Coordinates the single active [VaultSession] in process memory.
 *
 * Locking zeroes the VMK and derived keys, clears UI state, and emits a lock event so navigation
 * clears the back stack and returns to Unlock. Process death always starts locked.
 *
 * Also tracks foreground state and screen-off epochs so an async unlock or vault creation that
 * finishes after backgrounding or screen-off is immediately locked and rejected.
 */
class VaultSessionManager(
  private val scope: CoroutineScope,
  private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
  private val lockObj = Any()
  private var activeSession: VaultSession? = null
  private var activeRepository: VaultRepository? = null
  private var isForeground: Boolean = true
  private var lifecycleEpoch: Long = 0L
  private var lastInteractionElapsedMs: Long = clockMs()
  private var pickerExceptionDeadlineMs: Long? = null
  private var activePickerKind: SystemPickerKind = SystemPickerKind.NONE
  private var activePickerSession: VaultSession? = null
  private var activePickerRepository: VaultRepository? = null
  private var inactivityJob: Job? = null
  private var pickerTimeoutJob: Job? = null
  private var beforeLockHook: ((VaultSession) -> Unit)? = null
  private var beforeLockHookWithRepository: ((VaultSession, VaultRepository?) -> Unit)? = null
  private var onVaultUnlockedHook: (() -> Unit)? = null
  private var invokingBeforeLockHook: Boolean = false
  private var backupInProgress: Boolean = false
  private var videoPlaybackActive: Boolean = false
  private var hasPendingCreation: Boolean = false
  private var lastLockWasManualForNav: Boolean = false

  private val _state = MutableStateFlow(VaultSessionState())
  val state: StateFlow<VaultSessionState> = _state.asStateFlow()

  private val _lockEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  val lockEvents: SharedFlow<Unit> = _lockEvents.asSharedFlow()

  private val _backgroundEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  val backgroundEvents: SharedFlow<Unit> = _backgroundEvents.asSharedFlow()

  private val _creationInterruptedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  val creationInterruptedEvents: SharedFlow<Unit> = _creationInterruptedEvents.asSharedFlow()

  fun setBeforeLockHook(hook: ((VaultSession) -> Unit)?) {
    synchronized(lockObj) {
      beforeLockHook = hook
    }
  }

  fun setBeforeLockHookWithRepository(hook: ((VaultSession, VaultRepository?) -> Unit)?) {
    synchronized(lockObj) {
      beforeLockHookWithRepository = hook
    }
  }

  fun setOnVaultUnlockedHook(hook: (() -> Unit)?) {
    synchronized(lockObj) {
      onVaultUnlockedHook = hook
    }
  }

  fun currentSession(): VaultSession? = synchronized(lockObj) {
    activeSession?.takeIf { it.isActive }
  }

  fun currentRepository(): VaultRepository? = synchronized(lockObj) {
    if (activeSession?.isActive == true) activeRepository else null
  }

  fun currentBinding(): SessionBinding? = synchronized(lockObj) {
    val s = activeSession?.takeIf { it.isActive } ?: return@synchronized null
    val r = activeRepository ?: return@synchronized null
    SessionBinding(session = s, repository = r)
  }

  /**
   * Captures the current foreground/screen-off epoch before launching an async unlock or
   * vault creation. Returns `-1L` if the app is already in the background.
   */
  fun beginUnlockAttempt(): Long = synchronized(lockObj) {
    if (!isForeground) -1L else lifecycleEpoch
  }

  /**
   * Marks that an uncommitted vault creation is showing a recovery code / awaiting confirmation
   * so backgrounding, screen off, and inactivity timeout wipe and reset setup.
   */
  fun beginPendingCreation() {
    synchronized(lockObj) {
      hasPendingCreation = true
      lastInteractionElapsedMs = clockMs()
      scheduleInactivityCheckLocked()
    }
  }

  fun endPendingCreation() {
    synchronized(lockObj) {
      hasPendingCreation = false
      if (activeSession?.isActive != true) {
        cancelInactivityTimerLocked()
      }
    }
  }

  fun consumeImportLockedNotice() {
    synchronized(lockObj) {
      _state.update { it.copy(importLockedWhilePickerOpen = false) }
    }
  }

  fun consumeExportLockedNotice() {
    synchronized(lockObj) {
      _state.update { it.copy(exportLockedWhilePickerOpen = false) }
    }
  }

  fun markExportLockedWhilePickerOpen() {
    synchronized(lockObj) {
      _state.update { it.copy(exportLockedWhilePickerOpen = true) }
    }
  }

  fun consumeLastLockWasManual(): Boolean = synchronized(lockObj) {
    val wasManual = _state.value.lastLockWasManual
    if (wasManual) {
      _state.update { it.copy(lastLockWasManual = false) }
    }
    wasManual
  }

  fun consumeLastLockWasManualForNavigation(): Boolean = synchronized(lockObj) {
    val wasManual = lastLockWasManualForNav
    lastLockWasManualForNav = false
    wasManual
  }

  /**
   * Starts [session] ONLY if the app is currently in the foreground and (when [attemptEpoch] is
   * provided) has not been backgrounded or had the screen turned off since the attempt began.
   * Rejected sessions are locked and wiped immediately.
   */
  fun startSession(
    session: VaultSession,
    requireNewPassphrase: Boolean = false,
    attemptEpoch: Long? = null,
    repository: VaultRepository? = null,
  ): Boolean {
    if (repository != null && repository.vaultExists()) {
      if (repository.verifySessionMatchesRepository(session) != null) {
        session.lock()
        return false
      }
    }
    val oldSession: VaultSession?
    val rejected: Boolean
    synchronized(lockObj) {
      rejected = !isForeground || (attemptEpoch != null && (attemptEpoch < 0L || attemptEpoch != lifecycleEpoch))
      if (rejected) {
        oldSession = null
      } else {
        oldSession = activeSession
        activeSession = session
        activeRepository = repository
        hasPendingCreation = false
        lastInteractionElapsedMs = clockMs()
        pickerExceptionDeadlineMs = null
        activePickerKind = SystemPickerKind.NONE
        activePickerSession = null
        activePickerRepository = null
        pickerTimeoutJob?.cancel()
        pickerTimeoutJob = null
        _state.update {
          it.copy(
            isUnlocked = true,
            activeVaultSlotId = repository?.slotId,
            activeVaultSecurityMode = session.securityMode,
            requireNewPassphrase = requireNewPassphrase,
            recoveryWithoutPassphraseNotice = false,
            isPickerExceptionActive = false,
            lastLockWasManual = false,
          )
        }
        scheduleInactivityCheckLocked()
      }
    }
    if (rejected) {
      session.lock()
      return false
    }
    if (oldSession != null && oldSession !== session) {
      oldSession.lock()
    }
    val unlockedHook = synchronized(lockObj) { onVaultUnlockedHook }
    unlockedHook?.invoke()
    return true
  }

  fun completeRecoveryPassphraseReset() {
    synchronized(lockObj) {
      if (activeSession?.isActive != true) return
      _state.update {
        it.copy(
          requireNewPassphrase = false,
          recoveryWithoutPassphraseNotice = false,
        )
      }
      lastInteractionElapsedMs = clockMs()
      scheduleInactivityCheckLocked()
    }
  }

  /**
   * Opens a recovery-unlocked Fortress session without writing a new passphrase envelope to disk.
   * The vault stays in [SecurityMode.HARDWARE_BOUND]; the user will need the recovery code again
   * on the next unlock and is shown a notice to create a backup during this session.
   */
  fun continueWithoutNewPassphraseForSession() {
    synchronized(lockObj) {
      if (activeSession?.isActive != true) return
      _state.update {
        it.copy(
          requireNewPassphrase = false,
          recoveryWithoutPassphraseNotice = true,
        )
      }
      lastInteractionElapsedMs = clockMs()
      scheduleInactivityCheckLocked()
    }
  }

  fun setAutoLockTimeout(timeout: AutoLockTimeout) {
    synchronized(lockObj) {
      _state.update { it.copy(autoLockTimeout = timeout) }
      if (activeSession?.isActive == true || hasPendingCreation) {
        scheduleInactivityCheckLocked()
      }
    }
  }

  /**
   * Keeps the session open during an active foreground backup while progress is displayed.
   * Does NOT extend the system file picker exception; backgrounding, screen off, and manual
   * lock still lock immediately and cancel the backup.
   */
  fun setBackupInProgress(active: Boolean) {
    synchronized(lockObj) {
      backupInProgress = active
      updateInactivityPauseLocked()
    }
  }

  /**
   * Pauses the inactivity auto-lock timer only while a video is really playing in the foreground.
   * Independent of [setBackupInProgress] so ending one never unpauses the other.
   * Backgrounding, screen off, and manual lock still lock immediately.
   */
  fun setVideoPlaybackActive(active: Boolean) {
    synchronized(lockObj) {
      val wasActive = videoPlaybackActive
      videoPlaybackActive = active
      if (active) {
        cancelInactivityTimerLocked()
      } else if (wasActive && !backupInProgress && (activeSession?.isActive == true || hasPendingCreation)) {
        lastInteractionElapsedMs = clockMs()
        scheduleInactivityCheckLocked()
      }
    }
  }

  private fun isInactivityTimerPausedLocked(): Boolean = backupInProgress || videoPlaybackActive

  private fun updateInactivityPauseLocked() {
    if (isInactivityTimerPausedLocked()) {
      cancelInactivityTimerLocked()
    } else if (activeSession?.isActive == true || hasPendingCreation) {
      lastInteractionElapsedMs = clockMs()
      scheduleInactivityCheckLocked()
    }
  }

  fun recordUserInteraction() {
    synchronized(lockObj) {
      if (activeSession?.isActive != true && !hasPendingCreation) return
      lastInteractionElapsedMs = clockMs()
      scheduleInactivityCheckLocked()
    }
  }

  /**
   * Called ONLY when this app launches the system file picker.
   * Allows the app to stay unlocked in the background for at most 2 minutes while the picker is open.
   */
  fun beginSystemFilePickerException(
    pickerKind: SystemPickerKind = SystemPickerKind.IMPORT,
    session: VaultSession? = null,
    repository: VaultRepository? = null,
  ) {
    synchronized(lockObj) {
      val current = activeSession?.takeIf { it.isActive } ?: return
      val targetSession = session ?: current
      if (targetSession !== current || !targetSession.isActive) return
      val deadline = clockMs() + VaultConstants.PICKER_EXCEPTION_MAX_MS
      pickerExceptionDeadlineMs = deadline
      activePickerKind = pickerKind
      activePickerSession = targetSession
      activePickerRepository = repository ?: activeRepository
      _state.update { it.copy(isPickerExceptionActive = true) }
      pickerTimeoutJob?.cancel()
      pickerTimeoutJob = scope.launch {
        delay(VaultConstants.PICKER_EXCEPTION_MAX_MS)
        val shouldLock = synchronized(lockObj) {
          val activeDeadline = pickerExceptionDeadlineMs
          activeDeadline != null && clockMs() >= activeDeadline
        }
        if (shouldLock) {
          lock()
        }
      }
    }
  }

  /**
   * Must be called as soon as the system file picker returns or is cancelled.
   */
  fun endSystemFilePickerException() {
    endSystemFilePickerExceptionWithContext()
  }

  /**
   * Ends the picker exception and returns the exact session and repository that launched the
   * picker, along with whether that session is still the currently active unlocked session.
   */
  fun endSystemFilePickerExceptionWithContext(): PickerReturnResult {
    val expired: Boolean
    val capturedSession: VaultSession?
    val capturedRepository: VaultRepository?
    val matchesActive: Boolean
    synchronized(lockObj) {
      val deadline = pickerExceptionDeadlineMs
      expired = deadline != null && clockMs() >= deadline
      val wasImport = activePickerKind == SystemPickerKind.IMPORT
      val wasExport = activePickerKind == SystemPickerKind.EXPORT
      capturedSession = activePickerSession
      capturedRepository = activePickerRepository
      matchesActive = !expired &&
        capturedSession != null &&
        capturedSession.isActive &&
        activeSession === capturedSession
      if (expired && wasImport) {
        _state.update { it.copy(importLockedWhilePickerOpen = true) }
      }
      if (expired && wasExport) {
        _state.update { it.copy(exportLockedWhilePickerOpen = true) }
      }
      pickerExceptionDeadlineMs = null
      activePickerKind = SystemPickerKind.NONE
      activePickerSession = null
      activePickerRepository = null
      pickerTimeoutJob?.cancel()
      pickerTimeoutJob = null
      _state.update { it.copy(isPickerExceptionActive = false) }
      if (!expired && activeSession?.isActive == true) {
        lastInteractionElapsedMs = clockMs()
        scheduleInactivityCheckLocked()
      }
    }
    if (expired) {
      lock()
    }
    return PickerReturnResult(
      session = capturedSession,
      repository = capturedRepository,
      expired = expired,
      stillMatchesActiveSession = matchesActive,
    )
  }

  fun onAppBackgrounded() {
    val shouldLock: Boolean
    val shouldInterruptCreation: Boolean
    val shouldEmitBackgroundClear: Boolean
    synchronized(lockObj) {
      isForeground = false
      val deadline = pickerExceptionDeadlineMs
      val pickerActive = deadline != null && clockMs() < deadline
      if (!pickerActive) {
        lifecycleEpoch += 1L
        shouldEmitBackgroundClear = true
        shouldInterruptCreation = hasPendingCreation
        hasPendingCreation = false
        shouldLock = activeSession?.isActive == true
      } else {
        shouldEmitBackgroundClear = false
        shouldInterruptCreation = false
        shouldLock = false
      }
    }
    if (shouldEmitBackgroundClear) {
      _backgroundEvents.tryEmit(Unit)
    }
    if (shouldInterruptCreation) {
      _creationInterruptedEvents.tryEmit(Unit)
    }
    if (shouldLock) {
      lock()
    }
  }

  fun onScreenOff() {
    val shouldInterruptCreation: Boolean
    synchronized(lockObj) {
      lifecycleEpoch += 1L
      shouldInterruptCreation = hasPendingCreation
      hasPendingCreation = false
    }
    _backgroundEvents.tryEmit(Unit)
    if (shouldInterruptCreation) {
      _creationInterruptedEvents.tryEmit(Unit)
    }
    // Always lock immediately on screen off, even if a picker exception was active.
    lock()
  }

  fun onAppForegrounded() {
    val shouldLock: Boolean
    val shouldInterruptCreation: Boolean
    synchronized(lockObj) {
      isForeground = true
      val now = clockMs()
      val deadline = pickerExceptionDeadlineMs
      val pickerExpired = deadline != null && now >= deadline
      val inactivityExpired =
        !isInactivityTimerPausedLocked() && (now - lastInteractionElapsedMs >= _state.value.autoLockTimeout.durationMs)
      shouldInterruptCreation = hasPendingCreation && inactivityExpired
      if (shouldInterruptCreation) {
        hasPendingCreation = false
      }
      shouldLock = activeSession?.isActive == true && (pickerExpired || inactivityExpired)
    }
    if (shouldInterruptCreation) {
      _creationInterruptedEvents.tryEmit(Unit)
    }
    if (shouldLock) {
      lock()
    } else {
      synchronized(lockObj) {
        scheduleInactivityCheckLocked()
      }
    }
  }

  fun lock(isManual: Boolean = false) {
    val sessionToLock: VaultSession?
    val repoToLock: VaultRepository?
    val wasUnlocked: Boolean
    val hookToRun: ((VaultSession) -> Unit)?
    val hookWithRepoToRun: ((VaultSession, VaultRepository?) -> Unit)?
    val interruptedCreation: Boolean
    synchronized(lockObj) {
      sessionToLock = activeSession
      repoToLock = activeRepository
      wasUnlocked = activeSession != null || _state.value.isUnlocked
      interruptedCreation = hasPendingCreation
      hasPendingCreation = false
      val wasImportPickerOpen = activePickerKind == SystemPickerKind.IMPORT
      val wasExportPickerOpen = activePickerKind == SystemPickerKind.EXPORT
      if (!invokingBeforeLockHook && sessionToLock?.isActive == true) {
        invokingBeforeLockHook = true
        hookWithRepoToRun = beforeLockHookWithRepository
        hookToRun = if (hookWithRepoToRun == null) beforeLockHook else null
      } else {
        hookWithRepoToRun = null
        hookToRun = null
      }
      activeSession = null
      activeRepository = null
      pickerExceptionDeadlineMs = null
      activePickerKind = SystemPickerKind.NONE
      activePickerSession = null
      activePickerRepository = null
      backupInProgress = false
      videoPlaybackActive = false
      cancelInactivityTimerLocked()
      pickerTimeoutJob?.cancel()
      pickerTimeoutJob = null
      lastLockWasManualForNav = isManual
      _state.update {
        it.copy(
          isUnlocked = false,
          activeVaultSlotId = null,
          activeVaultSecurityMode = null,
          requireNewPassphrase = false,
          recoveryWithoutPassphraseNotice = false,
          isPickerExceptionActive = false,
          importLockedWhilePickerOpen = it.importLockedWhilePickerOpen || wasImportPickerOpen,
          exportLockedWhilePickerOpen = it.exportLockedWhilePickerOpen || wasExportPickerOpen,
          lastLockWasManual = isManual || it.lastLockWasManual,
        )
      }
    }

    try {
      // Best-effort encrypted save of dirty notes using the exact session & repository that were open.
      if (sessionToLock != null) {
        try {
          when {
            hookWithRepoToRun != null -> hookWithRepoToRun.invoke(sessionToLock, repoToLock)
            hookToRun != null -> hookToRun.invoke(sessionToLock)
          }
        } catch (_: Exception) {
          // If saving fails on lock, discard unsaved state and continue locking fail-closed.
        }
      }
    } finally {
      synchronized(lockObj) {
        invokingBeforeLockHook = false
      }
      sessionToLock?.lock()
      if (interruptedCreation) {
        _creationInterruptedEvents.tryEmit(Unit)
      }
      if (wasUnlocked) {
        _lockEvents.tryEmit(Unit)
      }
    }
  }

  private fun cancelInactivityTimerLocked() {
    inactivityJob?.cancel()
    inactivityJob = null
    _state.update { it.copy(autoLockSecondsLeft = null) }
  }

  private fun scheduleInactivityCheckLocked() {
    cancelInactivityTimerLocked()
    if ((activeSession?.isActive != true && !hasPendingCreation) || isInactivityTimerPausedLocked()) return
    val timeoutMs = _state.value.autoLockTimeout.durationMs
    val elapsedSinceInteraction = (clockMs() - lastInteractionElapsedMs).coerceAtLeast(0L)
    val remainingMs = (timeoutMs - elapsedSinceInteraction).coerceAtLeast(0L)
    inactivityJob = scope.launch {
      var leftMs = minOf(remainingMs, AUTO_LOCK_WARNING_MS)
      delay(remainingMs - leftMs)
      while (leftMs > 0L) {
        val seconds = ((leftMs + 999L) / 1_000L).toInt()
        synchronized(lockObj) {
          // Cancelling happens under the same lock, so a stale timer can never bring the warning back.
          if (!isActive) return@launch
          if (activeSession?.isActive != true && !hasPendingCreation) {
            _state.update { it.copy(autoLockSecondsLeft = null) }
            return@launch
          }
          _state.update { it.copy(autoLockSecondsLeft = seconds) }
        }
        val stepMs = (leftMs - 1L) % 1_000L + 1L
        delay(stepMs)
        leftMs -= stepMs
      }
      val lockVaultNow: Boolean
      val interruptCreationNow: Boolean
      synchronized(lockObj) {
        val timedOut = !isInactivityTimerPausedLocked() &&
          (clockMs() - lastInteractionElapsedMs) >= _state.value.autoLockTimeout.durationMs
        lockVaultNow = activeSession?.isActive == true && timedOut
        interruptCreationNow = hasPendingCreation && timedOut
        if (interruptCreationNow) {
          hasPendingCreation = false
        }
      }
      if (interruptCreationNow) {
        _creationInterruptedEvents.tryEmit(Unit)
      }
      if (lockVaultNow) {
        lock()
      }
    }
  }

  companion object {
    /** How long before auto-lock the countdown appears. */
    const val AUTO_LOCK_WARNING_MS = 15_000L
  }
}
