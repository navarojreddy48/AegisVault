package com.aegisvault.app.vault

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

data class VaultSessionState(
  val isUnlocked: Boolean = false,
  val requireNewPassphrase: Boolean = false,
  val recoveryWithoutPassphraseNotice: Boolean = false,
  val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.DEFAULT,
  val isPickerExceptionActive: Boolean = false,
  val importLockedWhilePickerOpen: Boolean = false,
  val exportLockedWhilePickerOpen: Boolean = false,
  val lastLockWasManual: Boolean = false,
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
  private var isForeground: Boolean = true
  private var lifecycleEpoch: Long = 0L
  private var lastInteractionElapsedMs: Long = clockMs()
  private var pickerExceptionDeadlineMs: Long? = null
  private var activePickerKind: SystemPickerKind = SystemPickerKind.NONE
  private var inactivityJob: Job? = null
  private var pickerTimeoutJob: Job? = null
  private var beforeLockHook: ((VaultSession) -> Unit)? = null
  private var invokingBeforeLockHook: Boolean = false
  private var backupInProgress: Boolean = false
  private var hasPendingCreation: Boolean = false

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

  fun currentSession(): VaultSession? = synchronized(lockObj) {
    activeSession?.takeIf { it.isActive }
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
        inactivityJob?.cancel()
        inactivityJob = null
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

  /**
   * Starts [session] ONLY if the app is currently in the foreground and (when [attemptEpoch] is
   * provided) has not been backgrounded or had the screen turned off since the attempt began.
   * Rejected sessions are locked and wiped immediately.
   */
  fun startSession(
    session: VaultSession,
    requireNewPassphrase: Boolean = false,
    attemptEpoch: Long? = null,
  ): Boolean {
    val oldSession: VaultSession?
    val rejected: Boolean
    synchronized(lockObj) {
      rejected = !isForeground || (attemptEpoch != null && (attemptEpoch < 0L || attemptEpoch != lifecycleEpoch))
      if (rejected) {
        oldSession = null
      } else {
        oldSession = activeSession
        activeSession = session
        hasPendingCreation = false
        lastInteractionElapsedMs = clockMs()
        pickerExceptionDeadlineMs = null
        activePickerKind = SystemPickerKind.NONE
        pickerTimeoutJob?.cancel()
        pickerTimeoutJob = null
        _state.update {
          it.copy(
            isUnlocked = true,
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
      if (active) {
        inactivityJob?.cancel()
        inactivityJob = null
      } else if (activeSession?.isActive == true || hasPendingCreation) {
        lastInteractionElapsedMs = clockMs()
        scheduleInactivityCheckLocked()
      }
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
  fun beginSystemFilePickerException(pickerKind: SystemPickerKind = SystemPickerKind.IMPORT) {
    synchronized(lockObj) {
      if (activeSession?.isActive != true) return
      val deadline = clockMs() + VaultConstants.PICKER_EXCEPTION_MAX_MS
      pickerExceptionDeadlineMs = deadline
      activePickerKind = pickerKind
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
    val expired: Boolean
    synchronized(lockObj) {
      val deadline = pickerExceptionDeadlineMs
      expired = deadline != null && clockMs() >= deadline
      val wasImport = activePickerKind == SystemPickerKind.IMPORT
      val wasExport = activePickerKind == SystemPickerKind.EXPORT
      if (expired && wasImport) {
        _state.update { it.copy(importLockedWhilePickerOpen = true) }
      }
      if (expired && wasExport) {
        _state.update { it.copy(exportLockedWhilePickerOpen = true) }
      }
      pickerExceptionDeadlineMs = null
      activePickerKind = SystemPickerKind.NONE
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
        !backupInProgress && (now - lastInteractionElapsedMs >= _state.value.autoLockTimeout.durationMs)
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
    val wasUnlocked: Boolean
    val hookToRun: ((VaultSession) -> Unit)?
    val interruptedCreation: Boolean
    synchronized(lockObj) {
      sessionToLock = activeSession
      wasUnlocked = activeSession != null || _state.value.isUnlocked
      interruptedCreation = hasPendingCreation
      hasPendingCreation = false
      val wasImportPickerOpen = activePickerKind == SystemPickerKind.IMPORT
      val wasExportPickerOpen = activePickerKind == SystemPickerKind.EXPORT
      hookToRun = if (!invokingBeforeLockHook && sessionToLock?.isActive == true) {
        invokingBeforeLockHook = true
        beforeLockHook
      } else {
        null
      }
      activeSession = null
      pickerExceptionDeadlineMs = null
      activePickerKind = SystemPickerKind.NONE
      backupInProgress = false
      inactivityJob?.cancel()
      inactivityJob = null
      pickerTimeoutJob?.cancel()
      pickerTimeoutJob = null
      _state.update {
        it.copy(
          isUnlocked = false,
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
      // Best-effort encrypted save of dirty notes before wiping session keys.
      if (hookToRun != null && sessionToLock != null) {
        try {
          hookToRun.invoke(sessionToLock)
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

  private fun scheduleInactivityCheckLocked() {
    inactivityJob?.cancel()
    if ((activeSession?.isActive != true && !hasPendingCreation) || backupInProgress) return
    val timeoutMs = _state.value.autoLockTimeout.durationMs
    val elapsedSinceInteraction = (clockMs() - lastInteractionElapsedMs).coerceAtLeast(0L)
    val remainingMs = (timeoutMs - elapsedSinceInteraction).coerceAtLeast(0L)
    inactivityJob = scope.launch {
      delay(remainingMs)
      val lockVaultNow: Boolean
      val interruptCreationNow: Boolean
      synchronized(lockObj) {
        val timedOut = !backupInProgress &&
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
}
