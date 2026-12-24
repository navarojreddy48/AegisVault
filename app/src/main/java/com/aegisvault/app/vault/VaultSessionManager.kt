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

data class VaultSessionState(
  val isUnlocked: Boolean = false,
  val requireNewPassphrase: Boolean = false,
  val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.DEFAULT,
  val isPickerExceptionActive: Boolean = false,
)

/**
 * Coordinates the single active [VaultSession] in process memory.
 *
 * Locking zeroes the VMK and derived keys, clears UI state, and emits a lock event so navigation
 * clears the back stack and returns to Unlock. Process death always starts locked.
 */
class VaultSessionManager(
  private val scope: CoroutineScope,
  private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
  private val lockObj = Any()
  private var activeSession: VaultSession? = null
  private var lastInteractionElapsedMs: Long = clockMs()
  private var pickerExceptionDeadlineMs: Long? = null
  private var inactivityJob: Job? = null
  private var pickerTimeoutJob: Job? = null
  private var beforeLockHook: ((VaultSession) -> Unit)? = null
  private var invokingBeforeLockHook: Boolean = false

  private val _state = MutableStateFlow(VaultSessionState())
  val state: StateFlow<VaultSessionState> = _state.asStateFlow()

  private val _lockEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  val lockEvents: SharedFlow<Unit> = _lockEvents.asSharedFlow()

  fun setBeforeLockHook(hook: ((VaultSession) -> Unit)?) {
    synchronized(lockObj) {
      beforeLockHook = hook
    }
  }

  fun currentSession(): VaultSession? = synchronized(lockObj) {
    activeSession?.takeIf { it.isActive }
  }

  fun startSession(
    session: VaultSession,
    requireNewPassphrase: Boolean = false,
  ) {
    val oldSession: VaultSession?
    synchronized(lockObj) {
      oldSession = activeSession
      activeSession = session
      lastInteractionElapsedMs = clockMs()
      pickerExceptionDeadlineMs = null
      pickerTimeoutJob?.cancel()
      pickerTimeoutJob = null
      _state.update {
        it.copy(
          isUnlocked = true,
          requireNewPassphrase = requireNewPassphrase,
          isPickerExceptionActive = false,
        )
      }
      scheduleInactivityCheckLocked()
    }
    if (oldSession != null && oldSession !== session) {
      oldSession.lock()
    }
  }

  fun completeRecoveryPassphraseReset() {
    synchronized(lockObj) {
      if (activeSession?.isActive != true) return
      _state.update { it.copy(requireNewPassphrase = false) }
      lastInteractionElapsedMs = clockMs()
      scheduleInactivityCheckLocked()
    }
  }

  fun setAutoLockTimeout(timeout: AutoLockTimeout) {
    synchronized(lockObj) {
      _state.update { it.copy(autoLockTimeout = timeout) }
      if (activeSession?.isActive == true) {
        scheduleInactivityCheckLocked()
      }
    }
  }

  fun recordUserInteraction() {
    synchronized(lockObj) {
      if (activeSession?.isActive != true) return
      lastInteractionElapsedMs = clockMs()
      scheduleInactivityCheckLocked()
    }
  }

  /**
   * Called ONLY when this app launches the system file picker.
   * Allows the app to stay unlocked in the background for at most 2 minutes while the picker is open.
   */
  fun beginSystemFilePickerException() {
    synchronized(lockObj) {
      if (activeSession?.isActive != true) return
      val deadline = clockMs() + VaultConstants.PICKER_EXCEPTION_MAX_MS
      pickerExceptionDeadlineMs = deadline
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
      pickerExceptionDeadlineMs = null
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
    val shouldLock = synchronized(lockObj) {
      if (activeSession?.isActive != true) return
      val deadline = pickerExceptionDeadlineMs
      if (deadline == null) {
        true
      } else {
        clockMs() >= deadline
      }
    }
    if (shouldLock) {
      lock()
    }
  }

  fun onScreenOff() {
    // Always lock immediately on screen off, even if a picker exception was active.
    lock()
  }

  fun onAppForegrounded() {
    val shouldLock = synchronized(lockObj) {
      if (activeSession?.isActive != true) return
      val now = clockMs()
      val deadline = pickerExceptionDeadlineMs
      val pickerExpired = deadline != null && now >= deadline
      val inactivityExpired = now - lastInteractionElapsedMs >= _state.value.autoLockTimeout.durationMs
      pickerExpired || inactivityExpired
    }
    if (shouldLock) {
      lock()
    } else {
      synchronized(lockObj) {
        scheduleInactivityCheckLocked()
      }
    }
  }

  fun lock() {
    val sessionToLock: VaultSession?
    val wasUnlocked: Boolean
    val hookToRun: ((VaultSession) -> Unit)?
    synchronized(lockObj) {
      sessionToLock = activeSession
      wasUnlocked = activeSession != null || _state.value.isUnlocked
      hookToRun = if (!invokingBeforeLockHook && sessionToLock?.isActive == true) {
        invokingBeforeLockHook = true
        beforeLockHook
      } else {
        null
      }
      activeSession = null
      pickerExceptionDeadlineMs = null
      inactivityJob?.cancel()
      inactivityJob = null
      pickerTimeoutJob?.cancel()
      pickerTimeoutJob = null
      _state.update {
        it.copy(
          isUnlocked = false,
          requireNewPassphrase = false,
          isPickerExceptionActive = false,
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
      if (wasUnlocked) {
        _lockEvents.tryEmit(Unit)
      }
    }
  }

  private fun scheduleInactivityCheckLocked() {
    inactivityJob?.cancel()
    if (activeSession?.isActive != true) return
    val timeoutMs = _state.value.autoLockTimeout.durationMs
    val elapsedSinceInteraction = (clockMs() - lastInteractionElapsedMs).coerceAtLeast(0L)
    val remainingMs = (timeoutMs - elapsedSinceInteraction).coerceAtLeast(0L)
    inactivityJob = scope.launch {
      delay(remainingMs)
      val shouldLock = synchronized(lockObj) {
        activeSession?.isActive == true &&
          (clockMs() - lastInteractionElapsedMs) >= _state.value.autoLockTimeout.durationMs
      }
      if (shouldLock) {
        lock()
      }
    }
  }
}
