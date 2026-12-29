package com.aegisvault.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Share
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
import androidx.compose.material3.OutlinedButton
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
import com.aegisvault.app.ui.theme.AegisButtonShape
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.viewmodel.ShareDialogStep
import com.aegisvault.app.ui.viewmodel.ShareOutput
import com.aegisvault.app.ui.viewmodel.ShareUiState

@Composable
fun ShareDialogsHost(
  shareState: ShareUiState,
  onContinueFromWarning: () -> Unit,
  onPassphraseChange: (String) -> Unit,
  onTogglePassphraseVisibility: () -> Unit,
  onSubmitPassphrase: () -> Unit,
  onUseFingerprint: () -> Unit,
  onDismiss: () -> Unit,
  onDismissStatusMessage: () -> Unit = {},
) {
  when (shareState.step) {
    ShareDialogStep.NONE -> {
      shareState.statusMessageRes?.let { msgRes ->
        AlertDialog(
          onDismissRequest = onDismissStatusMessage,
          modifier = GlassDialogSurfaceModifier(),
          containerColor = AegisDialogSurface,
          shape = AegisCardShape,
          icon = {
            Icon(
              imageVector = Icons.Outlined.WarningAmber,
              contentDescription = null,
              tint = if (shareState.statusIsError) {
                MaterialTheme.colorScheme.error
              } else {
                MaterialTheme.colorScheme.secondary
              },
            )
          },
          title = {
            Text(
              text = stringResource(if (shareState.output is ShareOutput.Print) R.string.print_action else R.string.share_action),
              style = MaterialTheme.typography.titleLarge,
            )
          },
          text = {
            Text(
              text = stringResource(msgRes),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          },
          confirmButton = {
            TextButton(
              onClick = onDismissStatusMessage,
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("share_status_dismiss_button"),
            ) {
              Text(text = stringResource(R.string.dashboard_action_dismiss))
            }
          },
        )
      }
    }

    ShareDialogStep.WARNING -> {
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
            text = stringResource(if (shareState.output is ShareOutput.Print) R.string.print_warning_title else R.string.share_warning_title),
            style = MaterialTheme.typography.titleLarge,
          )
        },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shareState.vaultLabel?.let { label ->
              Text(
                text = stringResource(R.string.share_dialog_vault_note, label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary,
              )
            }
            Text(
              text = stringResource(
                when (shareState.output) {
                  ShareOutput.Print -> R.string.print_warning_body
                  is ShareOutput.PasswordPdf -> R.string.pdf_password_warning_body
                  ShareOutput.File -> R.string.share_warning_body
                },
              ),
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
              .testTag("share_warning_continue_button"),
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
            ),
          ) {
            Text(text = stringResource(R.string.share_warning_continue))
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

    ShareDialogStep.REAUTH -> {
      val cooldownActive = shareState.cooldownSeconds > 0
      AlertDialog(
        onDismissRequest = { if (!shareState.isVerifying) onDismiss() },
        modifier = GlassDialogSurfaceModifier(),
        containerColor = AegisDialogSurface,
        shape = AegisCardShape,
        title = {
          Text(
            text = stringResource(R.string.share_reauth_title),
            style = MaterialTheme.typography.titleLarge,
          )
        },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            shareState.vaultLabel?.let { label ->
              Text(
                text = stringResource(R.string.share_dialog_vault_note, label),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary,
              )
            }
            Text(
              text = stringResource(R.string.share_reauth_body),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GlassTextField(
              value = shareState.passphraseInput,
              onValueChange = onPassphraseChange,
              enabled = !shareState.isVerifying && !cooldownActive,
              singleLine = true,
              label = { Text(stringResource(R.string.unlock_passphrase_label)) },
              visualTransformation = if (shareState.showPassphrase) {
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
                    imageVector = if (shareState.showPassphrase) {
                      Icons.Outlined.VisibilityOff
                    } else {
                      Icons.Outlined.Visibility
                    },
                    contentDescription = stringResource(
                      if (shareState.showPassphrase) R.string.action_hide_passphrase else R.string.action_show_passphrase,
                    ),
                  )
                }
              },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("share_reauth_passphrase_input"),
            )
            if (cooldownActive) {
              Text(
                text = stringResource(R.string.unlock_cooldown_message, shareState.cooldownSeconds),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("share_reauth_cooldown"),
              )
            }
            shareState.errorRes?.let { errRes ->
              Text(
                text = stringResource(errRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("share_reauth_error"),
              )
            }
            if (shareState.canUseBiometric) {
              OutlinedButton(
                onClick = onUseFingerprint,
                enabled = !shareState.isVerifying,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                  .fillMaxWidth()
                  .heightIn(min = 48.dp)
                  .testTag("share_reauth_fingerprint_button"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.Fingerprint,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = "  ${stringResource(R.string.share_reauth_use_fingerprint)}",
                )
              }
            }
          }
        },
        confirmButton = {
          Button(
            onClick = onSubmitPassphrase,
            enabled = !shareState.isVerifying && !cooldownActive && shareState.passphraseInput.isNotEmpty(),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("share_reauth_submit_button"),
          ) {
            if (shareState.isVerifying) {
              CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
              )
            } else {
              Text(text = stringResource(R.string.share_reauth_submit))
            }
          }
        },
        dismissButton = {
          TextButton(
            onClick = onDismiss,
            enabled = !shareState.isVerifying,
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(text = stringResource(R.string.action_cancel))
          }
        },
      )
    }

    ShareDialogStep.PREPARING -> {
      AlertDialog(
        onDismissRequest = {},
        modifier = GlassDialogSurfaceModifier(),
        containerColor = AegisDialogSurface,
        shape = AegisCardShape,
        title = {
          Text(
            text = stringResource(if (shareState.output is ShareOutput.Print) R.string.print_action else R.string.share_action),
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
              text = stringResource(if (shareState.output is ShareOutput.Print) R.string.print_in_progress else R.string.share_in_progress),
              style = MaterialTheme.typography.bodyMedium,
            )
          }
        },
        confirmButton = {},
      )
    }
  }
}

/**
 * Liquid Glass banner displayed on Home and Unlock whenever an in-memory share grant is live.
 * Intentionally never accepts or displays the shared file's name.
 */
@Composable
fun ShareGrantActiveBanner(
  onStopSharing: () -> Unit,
  modifier: Modifier = Modifier,
) {
  GlassCard(
    modifier = modifier
      .fillMaxWidth()
      .testTag("share_active_banner"),
    contentPadding = PaddingValues(14.dp),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.Share,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.secondary,
          modifier = Modifier.size(20.dp),
        )
        Text(
          text = stringResource(R.string.share_active_banner_text),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.weight(1f),
        )
      }
      Button(
        onClick = onStopSharing,
        shape = AegisButtonShape,
        colors = ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.error,
          contentColor = MaterialTheme.colorScheme.onError,
        ),
        modifier = Modifier
          .align(Alignment.End)
          .heightIn(min = 48.dp)
          .testTag("share_stop_button"),
      ) {
        Text(text = stringResource(R.string.share_stop_action))
      }
    }
  }
}
