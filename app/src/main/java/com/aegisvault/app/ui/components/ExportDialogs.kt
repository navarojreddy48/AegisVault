package com.aegisvault.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.viewmodel.ExportDialogStep
import com.aegisvault.app.ui.viewmodel.ExportUiState

@Composable
fun ExportDialogsHost(
  exportState: ExportUiState,
  vaultLabel: String? = null,
  onContinueFromWarning: () -> Unit,
  onPassphraseChange: (String) -> Unit,
  onTogglePassphraseVisibility: () -> Unit,
  onSubmitReauth: () -> Unit,
  onDismiss: () -> Unit,
) {
  when (exportState.step) {
    ExportDialogStep.NONE -> Unit

    ExportDialogStep.WARNING -> {
      AlertDialog(
        onDismissRequest = onDismiss,
        modifier = GlassDialogSurfaceModifier(),
        containerColor = AegisDialogSurface,
        shape = AegisCardShape,
        icon = {
          Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
          )
        },
        title = {
          Text(
            text = stringResource(R.string.export_warning_title),
            style = MaterialTheme.typography.titleLarge,
          )
        },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vaultLabel != null) {
              Text(
                text = stringResource(R.string.export_dialog_vault_note, vaultLabel),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary,
              )
            }
            Text(
              text = stringResource(R.string.export_warning_body),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        },
        confirmButton = {
          Button(
            onClick = onContinueFromWarning,
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("export_warning_continue_button"),
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
            ),
          ) {
            Text(text = stringResource(R.string.export_warning_continue))
          }
        },
        dismissButton = {
          TextButton(
            onClick = onDismiss,
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(text = stringResource(R.string.action_cancel))
          }
        },
      )
    }

    ExportDialogStep.REAUTH -> {
      AlertDialog(
        onDismissRequest = { if (!exportState.isVerifying) onDismiss() },
        modifier = GlassDialogSurfaceModifier(),
        containerColor = AegisDialogSurface,
        shape = AegisCardShape,
        title = {
          Text(
            text = stringResource(R.string.export_reauth_title),
            style = MaterialTheme.typography.titleLarge,
          )
        },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (vaultLabel != null) {
              Text(
                text = stringResource(R.string.export_dialog_vault_note, vaultLabel),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary,
              )
            }
            Text(
              text = stringResource(R.string.export_reauth_body),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GlassTextField(
              value = exportState.passphraseInput,
              onValueChange = onPassphraseChange,
              enabled = !exportState.isVerifying,
              singleLine = true,
              label = { Text(stringResource(R.string.unlock_passphrase_label)) },
              visualTransformation = if (exportState.showPassphrase) {
                VisualTransformation.None
              } else {
                PasswordVisualTransformation()
              },
              keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false,
              ),
              trailingIcon = {
                IconButton(onClick = onTogglePassphraseVisibility) {
                  Icon(
                    imageVector = if (exportState.showPassphrase) {
                      Icons.Outlined.VisibilityOff
                    } else {
                      Icons.Outlined.Visibility
                    },
                    contentDescription = stringResource(
                      if (exportState.showPassphrase) R.string.action_hide_passphrase else R.string.action_show_passphrase,
                    ),
                  )
                }
              },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("export_reauth_passphrase_input"),
            )
            exportState.errorRes?.let { errRes ->
              Text(
                text = stringResource(errRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
              )
            }
          }
        },
        confirmButton = {
          Button(
            onClick = onSubmitReauth,
            enabled = !exportState.isVerifying && exportState.passphraseInput.isNotEmpty(),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("export_reauth_submit_button"),
          ) {
            if (exportState.isVerifying) {
              CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
              )
            } else {
              Text(text = stringResource(R.string.export_reauth_submit))
            }
          }
        },
        dismissButton = {
          TextButton(
            onClick = onDismiss,
            enabled = !exportState.isVerifying,
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(text = stringResource(R.string.action_cancel))
          }
        },
      )
    }

    ExportDialogStep.EXPORTING -> {
      AlertDialog(
        onDismissRequest = {},
        modifier = GlassDialogSurfaceModifier(),
        containerColor = AegisDialogSurface,
        shape = AegisCardShape,
        title = {
          Text(
            text = stringResource(R.string.export_action),
            style = MaterialTheme.typography.titleLarge,
          )
        },
        text = {
          Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            CircularProgressIndicator(
              modifier = Modifier.size(22.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.secondary,
            )
            Text(
              text = stringResource(R.string.export_in_progress),
              style = MaterialTheme.typography.bodyMedium,
            )
          }
        },
        confirmButton = {},
      )
    }
  }
}
