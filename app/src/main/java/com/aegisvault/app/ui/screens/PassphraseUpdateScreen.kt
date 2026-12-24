package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateError
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateUiState
import com.aegisvault.app.vault.PassphraseStrength

@Composable
fun PassphraseUpdateScreen(
  isRecoveryReset: Boolean,
  uiState: PassphraseUpdateUiState,
  vaultLabel: String? = null,
  onNavigateBack: (() -> Unit)?,
  onLockVault: () -> Unit,
  onCurrentPassphraseChange: (String) -> Unit,
  onNewPassphraseChange: (String) -> Unit,
  onConfirmPassphraseChange: (String) -> Unit,
  onToggleShowPassphrase: () -> Unit,
  onSubmit: () -> Unit,
  onContinueWithoutNewPassphrase: () -> Unit = {},
) {
  BackHandler(enabled = isRecoveryReset, onBack = onLockVault)
  val topTitle = when {
    vaultLabel != null && isRecoveryReset -> stringResource(R.string.recovery_reset_title_vault, vaultLabel)
    vaultLabel != null -> stringResource(R.string.change_passphrase_title_vault, vaultLabel)
    isRecoveryReset -> stringResource(R.string.recovery_reset_title)
    else -> stringResource(R.string.change_passphrase_title)
  }
  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      AegisTopAppBar(
        title = topTitle,
        onNavigateBack = onNavigateBack,
        onLockClick = onLockVault,
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        modifier = Modifier
          .widthIn(max = 560.dp)
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {
        EyebrowLabel(
          text = stringResource(
            if (isRecoveryReset) R.string.recovery_reset_eyebrow else R.string.change_passphrase_eyebrow,
          ),
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = stringResource(
              if (isRecoveryReset) R.string.recovery_reset_headline else R.string.change_passphrase_headline,
            ),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
          )
          Text(
            text = stringResource(
              if (isRecoveryReset) R.string.recovery_reset_description else R.string.change_passphrase_description,
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        if (!isRecoveryReset) {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          ) {
            Row(
              modifier = Modifier.padding(16.dp),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalAlignment = Alignment.Top,
            ) {
              Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                  .padding(top = 2.dp)
                  .size(20.dp),
              )
              Text(
                text = stringResource(R.string.change_passphrase_old_copy_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        val visualTransformation = if (uiState.showPassphrase) {
          VisualTransformation.None
        } else {
          PasswordVisualTransformation()
        }
        val passwordKeyboard = KeyboardOptions(
          keyboardType = KeyboardType.Password,
          autoCorrectEnabled = false,
        )

        if (!isRecoveryReset) {
          OutlinedTextField(
            value = uiState.currentPassphrase,
            onValueChange = onCurrentPassphraseChange,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("passphrase_update_current_input"),
            enabled = !uiState.isWorking,
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            label = { Text(stringResource(R.string.change_passphrase_current_label)) },
            visualTransformation = visualTransformation,
            keyboardOptions = passwordKeyboard,
            colors = OutlinedTextFieldDefaults.colors(
              focusedContainerColor = MaterialTheme.colorScheme.surface,
              unfocusedContainerColor = MaterialTheme.colorScheme.surface,
              focusedBorderColor = MaterialTheme.colorScheme.secondary,
              unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
          )
        }

        OutlinedTextField(
          value = uiState.newPassphrase,
          onValueChange = onNewPassphraseChange,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("passphrase_update_new_input"),
          enabled = !uiState.isWorking,
          singleLine = true,
          shape = MaterialTheme.shapes.medium,
          label = { Text(stringResource(R.string.change_passphrase_new_label)) },
          visualTransformation = visualTransformation,
          keyboardOptions = passwordKeyboard,
          trailingIcon = {
            IconButton(
              onClick = onToggleShowPassphrase,
              modifier = Modifier.testTag("passphrase_update_toggle_visibility"),
            ) {
              Icon(
                imageVector = if (uiState.showPassphrase) {
                  Icons.Outlined.VisibilityOff
                } else {
                  Icons.Outlined.Visibility
                },
                contentDescription = stringResource(
                  if (uiState.showPassphrase) R.string.action_hide_passphrase else R.string.action_show_passphrase,
                ),
              )
            }
          },
          colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedBorderColor = MaterialTheme.colorScheme.secondary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
          ),
        )

        val strengthText = when {
          uiState.newPassphrase.isEmpty() -> stringResource(R.string.create_vault_strength_hint)
          uiState.strength == PassphraseStrength.TOO_SHORT -> stringResource(R.string.create_vault_strength_short)
          uiState.strength == PassphraseStrength.COMMON_PASSWORD -> stringResource(R.string.create_vault_strength_common)
          uiState.strength == PassphraseStrength.MINIMUM_MET -> stringResource(R.string.create_vault_strength_min)
          uiState.strength == PassphraseStrength.GOOD -> stringResource(R.string.create_vault_strength_good)
          else -> stringResource(R.string.create_vault_strength_strong)
        }
        Text(
          text = strengthText,
          style = MaterialTheme.typography.bodySmall,
          color = when {
            uiState.newPassphrase.isEmpty() -> MaterialTheme.colorScheme.onSurfaceVariant
            uiState.strength == PassphraseStrength.TOO_SHORT ||
              uiState.strength == PassphraseStrength.COMMON_PASSWORD -> MaterialTheme.colorScheme.error
            uiState.strength == PassphraseStrength.STRONG -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
          },
        )

        OutlinedTextField(
          value = uiState.confirmPassphrase,
          onValueChange = onConfirmPassphraseChange,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("passphrase_update_confirm_input"),
          enabled = !uiState.isWorking,
          singleLine = true,
          shape = MaterialTheme.shapes.medium,
          label = { Text(stringResource(R.string.change_passphrase_confirm_label)) },
          visualTransformation = visualTransformation,
          keyboardOptions = passwordKeyboard,
          colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedBorderColor = MaterialTheme.colorScheme.secondary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
          ),
        )

        uiState.error?.let { err ->
          val message = when (err) {
            PassphraseUpdateError.TOO_SHORT -> stringResource(R.string.create_vault_strength_short)
            PassphraseUpdateError.COMMON_PASSWORD -> stringResource(R.string.create_vault_strength_common)
            PassphraseUpdateError.MISMATCH -> stringResource(R.string.create_vault_mismatch)
            PassphraseUpdateError.HARDWARE_UNAVAILABLE -> stringResource(R.string.change_passphrase_hardware_unavailable)
            PassphraseUpdateError.HARDWARE_TEMPORARY_ERROR -> stringResource(R.string.unlock_error_hardware_key_temporary)
            PassphraseUpdateError.HARDWARE_KEY_MISMATCH -> stringResource(R.string.unlock_error_hardware_key_mismatch)
            PassphraseUpdateError.FAILED -> stringResource(R.string.change_passphrase_error_generic)
          }
          Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("passphrase_update_error_text"),
          )
        }

        if (isRecoveryReset && uiState.isFortressRecoveryBlocked) {
          Surface(
            modifier = Modifier
              .fillMaxWidth()
              .testTag("recovery_blocked_card"),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
          ) {
            Column(
              modifier = Modifier.padding(16.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Text(
                text = stringResource(R.string.recovery_blocked_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
              Text(
                text = stringResource(R.string.recovery_blocked_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
              Button(
                onClick = onSubmit,
                enabled = !uiState.isWorking,
                modifier = Modifier
                  .fillMaxWidth()
                  .heightIn(min = 48.dp)
                  .testTag("recovery_blocked_try_again_button"),
                shape = MaterialTheme.shapes.medium,
              ) {
                Text(text = stringResource(R.string.recovery_blocked_try_again))
              }
              OutlinedButton(
                onClick = onContinueWithoutNewPassphrase,
                enabled = !uiState.isWorking,
                modifier = Modifier
                  .fillMaxWidth()
                  .heightIn(min = 48.dp)
                  .testTag("recovery_blocked_continue_button"),
                shape = MaterialTheme.shapes.medium,
              ) {
                Text(text = stringResource(R.string.recovery_blocked_continue_without_passphrase))
              }
            }
          }
        }

        if (uiState.succeeded) {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.secondaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
          ) {
            Row(
              modifier = Modifier.padding(14.dp),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
              )
              Text(
                text = stringResource(
                  if (uiState.biometricTurnedOff) {
                    R.string.passphrase_changed_biometric_off
                  } else {
                    R.string.change_passphrase_success
                  },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
              )
            }
          }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Button(
          onClick = onSubmit,
          enabled = !uiState.isWorking,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag("passphrase_update_submit_button"),
          shape = MaterialTheme.shapes.medium,
          colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
          ),
        ) {
          if (uiState.isWorking) {
            CircularProgressIndicator(
              modifier = Modifier.size(20.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
            )
          } else {
            Text(
              text = stringResource(
                if (isRecoveryReset) R.string.recovery_reset_submit else R.string.change_passphrase_submit,
              ),
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }
      }
    }
  }
}
