package com.aegisvault.app.ui.viewmodel

import android.content.Context
import android.os.CancellationSignal
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegisvault.app.R
import com.aegisvault.app.crypto.BiometricCipherResult
import com.aegisvault.app.crypto.BiometricKeyManager
import com.aegisvault.app.crypto.CryptoResult
import com.aegisvault.app.crypto.MemoryWipe
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.platform.BiometricAvailability
import com.aegisvault.app.platform.BiometricHelper
import com.aegisvault.app.platform.BiometricPromptOutcome
import com.aegisvault.app.share.CreatedShareGrant
import com.aegisvault.app.share.ShareGrantStore
import com.aegisvault.app.ui.model.passphraseCheckErrorRes
import com.aegisvault.app.ui.viewer.PhotoCopyEdit
import com.aegisvault.app.ui.viewer.PhotoCopyMaker
import com.aegisvault.app.vault.UnlockBackoffTracker
import com.aegisvault.app.vault.VaultError
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultOperationResult
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.fileNameWithExtension
import com.aegisvault.app.login.isLogin
import com.aegisvault.app.platform.PrintContent
import com.aegisvault.app.ui.viewer.PageSource
import com.aegisvault.app.ui.viewer.PasswordPdfMaker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class ShareDialogStep {
  NONE,
  WARNING,
  REAUTH,
  PREPARING,
}

/** What happens to the item once the person has confirmed. */
sealed interface ShareOutput {
  data object File : ShareOutput

  data object Print : ShareOutput

  /** The shared copy is a PDF that needs [password]. */
  class PasswordPdf(val password: String) : ShareOutput
}

data class ShareUiState(
  val step: ShareDialogStep = ShareDialogStep.NONE,
  val vaultLabel: String? = null,
  val passphraseInput: String = "",
  val showPassphrase: Boolean = false,
  val isVerifying: Boolean = false,
  val cooldownSeconds: Int = 0,
  val canUseBiometric: Boolean = false,
  val errorRes: Int? = null,
  val statusMessageRes: Int? = null,
  val statusIsError: Boolean = false,
  val output: ShareOutput = ShareOutput.File,
  val printReady: Boolean = false,
)

/**
 * Coordinates the one-item, one-session confirmation and in-memory grant creation flow for Share.
 *
 * Security invariants:
 * - Fortress ([SecurityMode.HARDWARE_BOUND]) NEVER enables biometric confirmation.
 * - Everyday vault ([SecurityMode.STANDARD]) biometric confirmation must cryptographically decrypt
 *   this vault's existing biometric envelope using `BiometricPrompt.CryptoObject`; the decrypted VMK
 *   is wiped immediately and ONLY a successful decryption counts as approval.
 * - Reuses the per-vault [UnlockBackoffTracker] and NEVER resets it.
 * - Approval is valid for that single item and session only, and is wiped on lock.
 * - Does NOT end an already-created [ShareGrantStore] grant on vault lock (grants intentionally
 *   survive background lock until their deadline / screen off / unlock / stop).
 */
class ShareFlowViewModel : ViewModel() {
  private val _uiState = MutableStateFlow(ShareUiState())
  val uiState: StateFlow<ShareUiState> = _uiState.asStateFlow()

  private var targetItem: VaultItemMetadata? = null
  private var targetEdit: PhotoCopyEdit? = null
  private var targetOutput: ShareOutput = ShareOutput.File
  private var printContent: PrintContent? = null
  private var targetRepository: VaultRepository? = null
  private var targetSession: VaultSession? = null
  private var targetBackoffTracker: UnlockBackoffTracker? = null
  private var authorizedItemId: String? = null
  private var authorizedSession: VaultSession? = null
  private var activePromptCancellation: CancellationSignal? = null
  private var cooldownJob: Job? = null
  private var onFlowFinishedCallback: (() -> Unit)? = null

  companion object {
    /**
     * Checks whether fingerprint confirmation is currently allowed for [repository]/[session].
     * Mirrors UnlockScreen eligibility and unconditionally returns false for Fortress mode.
     */
    fun isBiometricShareAllowed(
      context: Context,
      repository: VaultRepository,
      session: VaultSession,
      availabilityOverride: BiometricAvailability? = null,
    ): Boolean {
      if (session.securityMode != SecurityMode.STANDARD) return false
      if (!repository.hasBiometricEnvelope()) return false
      val availability = availabilityOverride ?: BiometricHelper.checkAvailability(context)
      if (availability != BiometricAvailability.AVAILABLE) return false
      return !repository.isPassphraseReminderDue()
    }
  }

  fun requestShare(
    item: VaultItemMetadata,
    repository: VaultRepository,
    session: VaultSession,
    backoffTracker: UnlockBackoffTracker,
    vaultLabel: String,
    canOfferBiometric: Boolean,
    onFlowFinished: (() -> Unit)? = null,
    edit: PhotoCopyEdit? = null,
    output: ShareOutput = ShareOutput.File,
  ) {
    if (!session.isActive || repository.verifySessionMatchesRepository(session) != null) return
    cancelBiometricPrompt()
    targetItem = item
    targetEdit = edit
    targetOutput = output
    dropPrintContent()
    targetRepository = repository
    targetSession = session
    targetBackoffTracker = backoffTracker
    authorizedItemId = null
    authorizedSession = null
    onFlowFinishedCallback = onFlowFinished
    val allowBiometric = session.securityMode == SecurityMode.STANDARD && canOfferBiometric
    val remainingSec = remainingCooldownSeconds(backoffTracker)
    _uiState.value = ShareUiState(
      step = ShareDialogStep.WARNING,
      vaultLabel = vaultLabel,
      canUseBiometric = allowBiometric,
      cooldownSeconds = remainingSec,
      output = output,
    )
    if (remainingSec > 0) {
      startCooldownTicker(backoffTracker)
    }
  }

  fun proceedToReauth() {
    val tracker = targetBackoffTracker ?: return
    val session = targetSession ?: return
    if (!session.isActive) {
      dismissDialog()
      return
    }
    val remainingSec = remainingCooldownSeconds(tracker)
    _uiState.update {
      it.copy(
        step = ShareDialogStep.REAUTH,
        passphraseInput = "",
        showPassphrase = false,
        errorRes = null,
        cooldownSeconds = remainingSec,
        canUseBiometric = session.securityMode == SecurityMode.STANDARD && it.canUseBiometric,
      )
    }
    if (remainingSec > 0) {
      startCooldownTicker(tracker)
    }
  }

  fun updatePassphrase(value: String) {
    _uiState.update { it.copy(passphraseInput = value, errorRes = null) }
  }

  fun togglePassphraseVisibility() {
    _uiState.update { it.copy(showPassphrase = !it.showPassphrase) }
  }

  fun dismissDialog() {
    if (_uiState.value.step == ShareDialogStep.PREPARING) return
    cancelBiometricPrompt()
    cooldownJob?.cancel()
    cooldownJob = null
    targetItem = null
    targetEdit = null
    targetOutput = ShareOutput.File
    targetRepository = null
    targetSession = null
    targetBackoffTracker = null
    authorizedItemId = null
    authorizedSession = null
    val finished = onFlowFinishedCallback
    onFlowFinishedCallback = null
    _uiState.update {
      ShareUiState(
        statusMessageRes = it.statusMessageRes,
        statusIsError = it.statusIsError,
      )
    }
    finished?.invoke()
  }

  fun dismissStatusMessage() {
    _uiState.update { it.copy(statusMessageRes = null, statusIsError = false) }
  }

  fun showLaunchFailed() {
    _uiState.update {
      it.copy(
        step = ShareDialogStep.NONE,
        statusMessageRes = R.string.share_error_launch_failed,
        statusIsError = true,
      )
    }
  }

  fun verifyPassphraseAndShare(
    authority: String,
    context: Context?,
    onGrantReady: (CreatedShareGrant) -> Unit,
  ) {
    val item = targetItem ?: return
    val repo = targetRepository ?: return
    val session = targetSession ?: return
    val tracker = targetBackoffTracker ?: return
    val current = _uiState.value
    if (current.step != ShareDialogStep.REAUTH || current.isVerifying) return
    if (!session.isActive || repo.verifySessionMatchesRepository(session) != null) {
      clearOnLock()
      return
    }
    val remainingSec = remainingCooldownSeconds(tracker)
    if (remainingSec > 0) {
      _uiState.update {
        it.copy(
          cooldownSeconds = remainingSec,
          errorRes = null,
          passphraseInput = "",
        )
      }
      startCooldownTicker(tracker)
      return
    }

    val chars = current.passphraseInput.toCharArray()
    if (chars.isEmpty()) return
    _uiState.update { it.copy(isVerifying = true, errorRes = null) }
    viewModelScope.launch {
      try {
        val error = repo.checkPassphraseAsync(chars)
        if (!session.isActive || targetSession !== session || targetItem !== item) {
          clearOnLock()
          return@launch
        }
        if (error == null) {
          // Intentionally DO NOT reset tracker (per-vault wrong-passphrase delay rule).
          authorizedItemId = item.objectFileName()
          authorizedSession = session
          decryptAndCreateGrant(
            repository = repo,
            session = session,
            item = item,
            authority = authority,
            context = context,
            onGrantReady = onGrantReady,
          )
        } else {
          if (error == VaultError.UNLOCK_FAILED) tracker.recordFailure()
          val nextSec = remainingCooldownSeconds(tracker)
          _uiState.update {
            it.copy(
              isVerifying = false,
              passphraseInput = "",
              cooldownSeconds = nextSec,
              errorRes = passphraseCheckErrorRes(error, R.string.share_reauth_error),
            )
          }
          if (nextSec > 0) {
            startCooldownTicker(tracker)
          }
        }
      } finally {
        MemoryWipe.zero(chars)
      }
    }
  }

  fun startBiometricConfirmation(
    context: Context,
    authority: String,
    onGrantReady: (CreatedShareGrant) -> Unit,
  ) {
    val item = targetItem ?: return
    val repo = targetRepository ?: return
    val session = targetSession ?: return
    val current = _uiState.value
    if (current.step != ShareDialogStep.REAUTH || current.isVerifying) return
    // Fortress mode must never allow biometric confirmation.
    if (session.securityMode != SecurityMode.STANDARD || !current.canUseBiometric) return
    if (!session.isActive || repo.verifySessionMatchesRepository(session) != null) {
      clearOnLock()
      return
    }
    if (!isBiometricShareAllowed(context, repo, session)) {
      _uiState.update {
        it.copy(
          canUseBiometric = false,
          errorRes = R.string.share_biometric_unavailable,
        )
      }
      return
    }

    viewModelScope.launch {
      val vaultId = try {
        session.copyVaultId()
      } catch (_: IllegalStateException) {
        clearOnLock()
        return@launch
      }
      val envRes = withContext(Dispatchers.IO) { repo.readBiometricEnvelope(vaultId) }
      if (!session.isActive || targetSession !== session || targetItem !== item) {
        MemoryWipe.zero(vaultId)
        clearOnLock()
        return@launch
      }
      val envelope = when (envRes) {
        is VaultOperationResult.Success -> envRes.value
        is VaultOperationResult.Failure -> {
          MemoryWipe.zero(vaultId)
          _uiState.update {
            it.copy(
              canUseBiometric = false,
              errorRes = R.string.share_biometric_failed,
            )
          }
          return@launch
        }
      }
      val cipherRes = withContext(Dispatchers.Default) {
        BiometricKeyManager.createDecryptCipher(vaultId, envelope)
      }
      if (!session.isActive || targetSession !== session || targetItem !== item) {
        MemoryWipe.zero(vaultId)
        clearOnLock()
        return@launch
      }
      when (cipherRes) {
        is BiometricCipherResult.Ready -> {
          cancelBiometricPrompt()
          activePromptCancellation = BiometricHelper.authenticateWithCryptoObject(
            context = context,
            title = context.getString(R.string.share_biometric_prompt_title),
            subtitle = context.getString(R.string.share_biometric_prompt_subtitle),
            cipher = cipherRes.cipher,
          ) { outcome ->
            activePromptCancellation = null
            if (!session.isActive || targetSession !== session || targetItem !== item) {
              MemoryWipe.zero(vaultId)
              clearOnLock()
              return@authenticateWithCryptoObject
            }
            when (outcome) {
              is BiometricPromptOutcome.Authenticated -> {
                _uiState.update { it.copy(isVerifying = true, errorRes = null) }
                viewModelScope.launch {
                  val vmkRes = withContext(Dispatchers.Default) {
                    BiometricKeyManager.decryptVmkWithCipher(outcome.cipher, envelope, vaultId)
                  }
                  MemoryWipe.zero(vaultId)
                  handleBiometricDecryptionResult(
                    vmkRes = vmkRes,
                    repository = repo,
                    session = session,
                    item = item,
                    authority = authority,
                    context = context,
                    onGrantReady = onGrantReady,
                  )
                }
              }
              BiometricPromptOutcome.Cancelled -> {
                MemoryWipe.zero(vaultId)
              }
              BiometricPromptOutcome.Lockout -> {
                MemoryWipe.zero(vaultId)
                _uiState.update { it.copy(errorRes = R.string.unlock_biometric_lockout) }
              }
              BiometricPromptOutcome.Error -> {
                MemoryWipe.zero(vaultId)
                _uiState.update { it.copy(errorRes = R.string.share_biometric_failed) }
              }
            }
          }
        }
        BiometricCipherResult.KeyInvalidated,
        BiometricCipherResult.KeyMissing,
        BiometricCipherResult.HardwareUnavailable,
        BiometricCipherResult.Failed,
        -> {
          MemoryWipe.zero(vaultId)
          _uiState.update {
            it.copy(
              canUseBiometric = false,
              errorRes = R.string.share_biometric_failed,
            )
          }
        }
      }
    }
  }

  /**
   * Treats ONLY a successful cryptographic VMK decryption as approval, and ALWAYS zeroes the
   * decrypted VMK bytes immediately before continuing. Exposed as `internal` for unit testing.
   */
  internal suspend fun handleBiometricDecryptionResult(
    vmkRes: CryptoResult<ByteArray>,
    repository: VaultRepository,
    session: VaultSession,
    item: VaultItemMetadata,
    authority: String,
    context: Context?,
    onGrantReady: (CreatedShareGrant) -> Unit,
  ) {
    val approved = when (vmkRes) {
      is CryptoResult.Success -> {
        MemoryWipe.zero(vmkRes.value)
        true
      }
      is CryptoResult.Failure -> false
    }
    if (!approved) {
      _uiState.update {
        it.copy(
          isVerifying = false,
          errorRes = R.string.share_biometric_failed,
        )
      }
      return
    }
    if (!session.isActive || targetSession !== session || targetItem !== item) {
      clearOnLock()
      return
    }
    authorizedItemId = item.objectFileName()
    authorizedSession = session
    decryptAndCreateGrant(
      repository = repository,
      session = session,
      item = item,
      authority = authority,
      context = context,
      onGrantReady = onGrantReady,
    )
  }

  private suspend fun decryptAndCreateGrant(
    repository: VaultRepository,
    session: VaultSession,
    item: VaultItemMetadata,
    authority: String,
    context: Context?,
    onGrantReady: (CreatedShareGrant) -> Unit,
  ) {
    val edit = targetEdit
    val output = targetOutput
    val pageSource = PageSource.of(item)
    val okItem = authorizedItemId
    val okSession = authorizedSession
    // Single-use approval: consume immediately.
    authorizedItemId = null
    authorizedSession = null
    if (okItem != item.objectFileName() || okSession !== session || !session.isActive) {
      clearOnLock()
      return
    }
    _uiState.update {
      it.copy(
        step = ShareDialogStep.PREPARING,
        passphraseInput = "",
        showPassphrase = false,
        isVerifying = false,
        errorRes = null,
      )
    }
    val decRes = try {
      repository.readDecryptedItemBytesAsync(session, item)
    } catch (_: OutOfMemoryError) {
      null
    }
    val finished = onFlowFinishedCallback
    onFlowFinishedCallback = null
    when (decRes) {
      null, is VaultOperationResult.Failure -> {
        targetItem = null
        targetEdit = null
        targetOutput = ShareOutput.File
        targetRepository = null
        targetSession = null
        targetBackoffTracker = null
        _uiState.update {
          ShareUiState(
            step = ShareDialogStep.NONE,
            statusMessageRes = if (decRes == null) R.string.share_error_memory else R.string.share_error_damaged,
            statusIsError = true,
          )
        }
        finished?.invoke()
      }
      is VaultOperationResult.Success -> {
        val original = decRes.value
        // With an edit, only the edited copy may leave the vault. If it can't be made, share nothing.
        val plaintext = if (edit == null && output !is ShareOutput.PasswordPdf) {
          original
        } else {
          try {
            withContext(Dispatchers.Default) {
              when {
                output is ShareOutput.PasswordPdf -> pageSource?.let { PasswordPdfMaker.make(original, it, output.password) }
                edit != null -> PhotoCopyMaker.make(original, edit)
                else -> null
              }
            }
          } finally {
            MemoryWipe.zero(original)
          }
        }
        if (plaintext == null) {
          clearOnLock()
          _uiState.value = ShareUiState(
            statusMessageRes = if (output is ShareOutput.PasswordPdf) R.string.pdf_password_failed else R.string.share_error_copy,
            statusIsError = true,
          )
          finished?.invoke()
          return
        }
        if (!session.isActive || repository.verifySessionMatchesRepository(session) != null) {
          MemoryWipe.zero(plaintext)
          clearOnLock()
          finished?.invoke()
          return
        }
        if (output is ShareOutput.Print) {
          clearOnLock()
          finished?.invoke()
          if (pageSource == null) {
            MemoryWipe.zero(plaintext)
          } else {
            printContent = PrintContent(plaintext, pageSource)
            _uiState.value = ShareUiState(printReady = true)
          }
          return
        }
        val grant = ShareGrantStore.createGrantTakeOwnership(
          plaintextBytes = plaintext,
          // The original name may itself hold a detail that was covered.
          rawName = when {
            output is ShareOutput.PasswordPdf -> "${item.name.substringBeforeLast('.').ifBlank { "Document" }.take(200)}.pdf"
            edit == null -> item.fileNameWithExtension()
            else -> "Photo copy.jpg"
          },
          mimeType = when {
            output is ShareOutput.PasswordPdf -> "application/pdf"
            edit != null -> "image/jpeg"
            item.isLogin -> "text/plain"
            else -> item.mimeType
          },
          authority = authority,
          context = context,
        )
        targetItem = null
        targetEdit = null
        targetOutput = ShareOutput.File
        targetRepository = null
        targetSession = null
        targetBackoffTracker = null
        _uiState.value = ShareUiState(step = ShareDialogStep.NONE)
        finished?.invoke()
        onGrantReady(grant)
      }
    }
  }

  /** Hands over the item to print, once. The caller must wipe it. */
  fun takePrintContent(): PrintContent? {
    val content = printContent
    printContent = null
    _uiState.update { it.copy(printReady = false) }
    return content
  }

  fun showPrintFailed() {
    _uiState.value = ShareUiState(statusMessageRes = R.string.print_failed, statusIsError = true, output = ShareOutput.Print)
  }

  private fun dropPrintContent() {
    printContent?.wipe()
    printContent = null
  }

  fun cancelBiometricPrompt() {
    val signal = activePromptCancellation
    activePromptCancellation = null
    signal?.cancel()
  }

  /**
   * Clears confirmation dialogs, pending target, and single-use approval on lock.
   * Does NOT end an already-created [ShareGrantStore] grant (grants survive lock until expiry,
   * screen off, unlock, replacement, launch failure, or "Stop sharing").
   */
  fun clearOnLock() {
    dropPrintContent()
    cancelBiometricPrompt()
    cooldownJob?.cancel()
    cooldownJob = null
    targetItem = null
    targetEdit = null
    targetOutput = ShareOutput.File
    targetRepository = null
    targetSession = null
    targetBackoffTracker = null
    authorizedItemId = null
    authorizedSession = null
    val finished = onFlowFinishedCallback
    onFlowFinishedCallback = null
    _uiState.value = ShareUiState()
    finished?.invoke()
  }

  private fun remainingCooldownSeconds(tracker: UnlockBackoffTracker): Int {
    val ms = tracker.remainingDelayMs()
    return if (ms > 0L) ((ms + 999L) / 1000L).toInt() else 0
  }

  private fun startCooldownTicker(tracker: UnlockBackoffTracker) {
    cooldownJob?.cancel()
    cooldownJob = viewModelScope.launch {
      while (true) {
        val sec = remainingCooldownSeconds(tracker)
        _uiState.update { it.copy(cooldownSeconds = sec) }
        if (sec <= 0) break
        delay(250L)
      }
    }
  }

  override fun onCleared() {
    clearOnLock()
    super.onCleared()
  }
}
