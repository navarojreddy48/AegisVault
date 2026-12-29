package com.aegisvault.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.aegisvault.app.R
import com.aegisvault.app.vault.PdfEncryption

/** Asks for the password another person will need to open the shared PDF. Never saved. */
@Composable
fun PdfPasswordDialog(onUserInput: () -> Unit, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
  var password by remember { mutableStateOf("") }
  var repeated by remember { mutableStateOf("") }
  var visible by remember { mutableStateOf(false) }
  var errorRes by remember { mutableStateOf<Int?>(null) }
  AegisSimpleDialog(
    title = stringResource(R.string.pdf_password_title),
    body = stringResource(R.string.pdf_password_body),
    confirmLabel = stringResource(R.string.pdf_password_continue),
    confirmEnabled = password.isNotEmpty() && repeated.isNotEmpty(),
    onConfirm = {
      when {
        !PdfEncryption.isAllowed(password) -> errorRes = R.string.pdf_password_rule
        password != repeated -> errorRes = R.string.pdf_password_mismatch
        else -> onConfirm(password)
      }
    },
    onDismiss = onDismiss,
  ) {
    PassphraseField(
      value = password,
      label = stringResource(R.string.pdf_password_label),
      errorRes = errorRes,
      visible = visible,
      enabled = true,
      onValueChange = {
        onUserInput()
        password = it
        errorRes = null
      },
      onToggleVisible = { visible = !visible },
    )
    PassphraseField(
      value = repeated,
      label = stringResource(R.string.pdf_password_repeat),
      errorRes = null,
      visible = visible,
      enabled = true,
      onValueChange = {
        onUserInput()
        repeated = it
        errorRes = null
      },
      onToggleVisible = { visible = !visible },
    )
  }
}
