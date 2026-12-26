package com.aegisvault.app.ui.model

import androidx.annotation.StringRes
import com.aegisvault.app.R
import com.aegisvault.app.vault.VaultError

/** Text for a failed passphrase check. Only a wrong passphrase uses [wrongPassphraseRes]. */
@StringRes
fun passphraseCheckErrorRes(error: VaultError, @StringRes wrongPassphraseRes: Int): Int = when (error) {
  VaultError.UNLOCK_FAILED -> wrongPassphraseRes
  VaultError.HARDWARE_KEY_UNAVAILABLE -> R.string.unlock_error_hardware_key_missing
  VaultError.HARDWARE_KEY_TEMPORARY_ERROR -> R.string.unlock_error_hardware_key_temporary
  VaultError.HARDWARE_KEY_MISMATCH -> R.string.unlock_error_hardware_key_mismatch
  else -> R.string.passphrase_check_unavailable
}
