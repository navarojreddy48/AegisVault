package com.aegisvault.app.platform

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.aegisvault.app.R
import javax.crypto.Cipher

enum class BiometricAvailability {
  AVAILABLE,
  NO_HARDWARE,
  NONE_ENROLLED,
  NOT_STRONG_ENOUGH,
}

sealed class BiometricPromptOutcome {
  data class Authenticated(val cipher: Cipher) : BiometricPromptOutcome()
  data object Cancelled : BiometricPromptOutcome()
  data object Lockout : BiometricPromptOutcome()
  data object Error : BiometricPromptOutcome()
}

/**
 * Platform `android.hardware.biometrics.BiometricPrompt` helper bound strictly to
 * `BIOMETRIC_STRONG` (Class 3) with a `CryptoObject` and NO device PIN/pattern fallback.
 *
 * The success callback is NEVER treated as a boolean unlock check: callers must pass the
 * returned authenticated [Cipher] to `BiometricKeyManager` to encrypt or decrypt the VMK.
 */
object BiometricHelper {
  fun checkAvailability(context: Context): BiometricAvailability {
    val manager = context.getSystemService(BiometricManager::class.java)
      ?: return BiometricAvailability.NO_HARDWARE
    return when (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)) {
      BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.AVAILABLE
      BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricAvailability.NO_HARDWARE
      BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.NONE_ENROLLED
      BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
      BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
      -> BiometricAvailability.NOT_STRONG_ENOUGH
      else -> BiometricAvailability.NOT_STRONG_ENOUGH
    }
  }

  /**
   * Launches the platform biometric prompt bound to [cipher]. Returns a [CancellationSignal] that
   * the caller must cancel if the screen leaves foreground, locks, or is disposed.
   */
  fun authenticateWithCryptoObject(
    context: Context,
    title: CharSequence,
    subtitle: CharSequence,
    cipher: Cipher,
    onResult: (BiometricPromptOutcome) -> Unit,
  ): CancellationSignal {
    val cancellationSignal = CancellationSignal()
    val executor = ContextCompat.getMainExecutor(context)
    var delivered = false

    fun deliver(outcome: BiometricPromptOutcome) {
      if (delivered) return
      delivered = true
      onResult(outcome)
    }

    val prompt = BiometricPrompt.Builder(context)
      .setTitle(title)
      .setSubtitle(subtitle)
      .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
      .setNegativeButton(
        context.getString(R.string.biometric_cancel_use_passphrase),
        executor,
      ) { _, _ ->
        deliver(BiometricPromptOutcome.Cancelled)
      }
      .build()

    val callback = object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        val authenticatedCipher = result.cryptoObject?.cipher
        if (authenticatedCipher == null) {
          deliver(BiometricPromptOutcome.Error)
        } else {
          deliver(BiometricPromptOutcome.Authenticated(authenticatedCipher))
        }
      }

      override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
        val outcome = when (errorCode) {
          BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
          BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
          -> BiometricPromptOutcome.Cancelled
          BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
          BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT,
          -> BiometricPromptOutcome.Lockout
          else -> BiometricPromptOutcome.Error
        }
        deliver(outcome)
      }

      override fun onAuthenticationFailed() {
        // System prompt stays open for retries until success, cancel, or lockout.
      }
    }

    try {
      prompt.authenticate(
        BiometricPrompt.CryptoObject(cipher),
        cancellationSignal,
        executor,
        callback,
      )
    } catch (_: Exception) {
      deliver(BiometricPromptOutcome.Error)
    }

    return cancellationSignal
  }
}
