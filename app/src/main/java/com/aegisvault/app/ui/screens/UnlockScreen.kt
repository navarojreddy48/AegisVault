package com.aegisvault.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.Fingerprint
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
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.components.AegisBrandMark
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.RemoveUnfinishedSetupDialog
import com.aegisvault.app.ui.components.UnfinishedSetupCard
import com.aegisvault.app.ui.viewmodel.UnlockErrorType
import com.aegisvault.app.ui.viewmodel.UnlockMode
import com.aegisvault.app.ui.viewmodel.UnlockUiState

@Composable
fun UnlockScreen(
  uiState: UnlockUiState,
  vaultLabel: String? = null,
  showSwitchVault: Boolean = false,
  showAddAnotherVault: Boolean = false,
  hasUnfinishedSetup: Boolean = false,
  showRemoveUnfinishedDialog: Boolean = false,
  removeUnfinishedError: Boolean = false,
  onRequestRemoveUnfinishedSetup: () -> Unit = {},
  onDismissRemoveUnfinishedSetup: () -> Unit = {},
  onConfirmRemoveUnfinishedSetup: () -> Unit = {},
  onNavigateBack: (() -> Unit)?,
  onInputChange: (String) -> Unit,
  onToggleShowInput: () -> Unit,
  onSwitchMode: (UnlockMode) -> Unit,
  onUnlockClick: () -> Unit,
  onFingerprintUnlockClick: () -> Unit = {},
  onDismissExportLockedNotice: () -> Unit = {},
  onSwitchVaultClick: () -> Unit = {},
  onAddAnotherVaultClick: () -> Unit = {},
  onGoToCreateVault: () -> Unit,
) {
  val resolvedLabel = vaultLabel ?: stringResource(
    when {
      uiState.vaultDamaged -> R.string.vault_label_damaged
      uiState.vaultSecurityMode == SecurityMode.HARDWARE_BOUND -> R.string.vault_label_private
      else -> R.string.vault_label_everyday
    },
  )
  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      AegisTopAppBar(
        title = stringResource(R.string.unlock_title_for_vault, resolvedLabel),
        onNavigateBack = onNavigateBack,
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
        AegisBrandMark(size = 64.dp)

        EyebrowLabel(text = stringResource(R.string.unlock_eyebrow))

        if (hasUnfinishedSetup) {
          UnfinishedSetupCard(
            removeUnfinishedError = removeUnfinishedError,
            onRequestRemoveUnfinishedSetup = onRequestRemoveUnfinishedSetup,
            cardTestTag = "unlock_unfinished_setup_card",
            buttonTestTag = "unlock_remove_unfinished_button",
          )
        }

        if (uiState.exportLockedWhilePickerOpen) {
          Surface(
            modifier = Modifier
              .fillMaxWidth()
              .testTag("unlock_export_locked_notice"),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
          ) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Text(
                text = stringResource(R.string.unlock_export_locked_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
              )
              TextButton(
                onClick = onDismissExportLockedNotice,
                modifier = Modifier
                  .align(Alignment.End)
                  .heightIn(min = 48.dp),
              ) {
                Text(text = stringResource(R.string.dashboard_action_dismiss))
              }
            }
          }
        }

        val isRecovery = uiState.mode == UnlockMode.RECOVERY_CODE
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = when {
              uiState.vaultDamaged -> stringResource(R.string.unlock_damaged_title)
              isRecovery -> stringResource(R.string.unlock_recovery_headline)
              else -> resolvedLabel
            },
            style = MaterialTheme.typography.headlineMedium,
            color = if (uiState.vaultDamaged) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.testTag("unlock_vault_label"),
          )
          if (!uiState.vaultDamaged && uiState.vaultSecurityMode == SecurityMode.HARDWARE_BOUND) {
            Text(
              text = stringResource(R.string.unlock_mode_fortress_badge),
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.secondary,
              modifier = Modifier.testTag("unlock_fortress_badge"),
            )
          }
          Text(
            text = when {
              uiState.vaultDamaged -> stringResource(R.string.unlock_damaged_body)
              isRecovery -> stringResource(R.string.unlock_recovery_description)
              else -> stringResource(R.string.unlock_description)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        val visualTransformation = if (isRecovery || uiState.showInput) {
          VisualTransformation.None
        } else {
          PasswordVisualTransformation()
        }

        OutlinedTextField(
          value = uiState.input,
          onValueChange = onInputChange,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("unlock_input"),
          enabled = !uiState.vaultDamaged && !uiState.isWorking && uiState.cooldownSeconds == 0,
          singleLine = !isRecovery,
          maxLines = if (isRecovery) 2 else 1,
          shape = MaterialTheme.shapes.medium,
          label = {
            Text(
              stringResource(
                if (isRecovery) R.string.unlock_recovery_label else R.string.unlock_passphrase_label,
              ),
            )
          },
          visualTransformation = visualTransformation,
          keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false,
          ),
          trailingIcon = if (!isRecovery) {
            {
              IconButton(
                onClick = onToggleShowInput,
                modifier = Modifier.testTag("unlock_toggle_visibility"),
              ) {
                Icon(
                  imageVector = if (uiState.showInput) {
                    Icons.Outlined.VisibilityOff
                  } else {
                    Icons.Outlined.Visibility
                  },
                  contentDescription = stringResource(
                    if (uiState.showInput) R.string.action_hide_passphrase else R.string.action_show_passphrase,
                  ),
                )
              }
            }
          } else {
            null
          },
          colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedBorderColor = MaterialTheme.colorScheme.secondary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
          ),
        )

        uiState.errorType?.let { error ->
          val msg = when (error) {
            UnlockErrorType.CORRUPTED -> stringResource(R.string.unlock_error_corrupted)
            UnlockErrorType.VAULT_MISSING -> stringResource(R.string.unlock_error_missing)
            UnlockErrorType.HARDWARE_KEY_MISSING -> stringResource(R.string.unlock_error_hardware_key_missing)
            UnlockErrorType.HARDWARE_KEY_TEMPORARY_ERROR -> stringResource(R.string.unlock_error_hardware_key_temporary)
            UnlockErrorType.HARDWARE_KEY_MISMATCH -> stringResource(R.string.unlock_error_hardware_key_mismatch)
            UnlockErrorType.GENERIC -> stringResource(R.string.unlock_error_generic)
          }
          Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("unlock_error_text"),
          )
        }

        if (uiState.cooldownSeconds > 0) {
          Text(
            text = stringResource(R.string.unlock_cooldown_message, uiState.cooldownSeconds),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }

        uiState.biometricNoticeRes?.let { noticeRes ->
          Text(
            text = stringResource(noticeRes),
            style = MaterialTheme.typography.bodySmall,
            color = if (uiState.biometricNoticeIsError) {
              MaterialTheme.colorScheme.error
            } else {
              MaterialTheme.colorScheme.secondary
            },
            modifier = Modifier.testTag("unlock_biometric_notice"),
          )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Button(
          onClick = onUnlockClick,
          enabled = !uiState.vaultDamaged && !uiState.isWorking && uiState.cooldownSeconds == 0 && uiState.input.isNotEmpty(),
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag("unlock_submit_button"),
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
            Spacer(modifier = Modifier.size(10.dp))
            Text(
              text = stringResource(R.string.unlock_working),
              style = MaterialTheme.typography.labelLarge,
            )
          } else {
            Text(
              text = stringResource(
                if (isRecovery) R.string.unlock_recovery_submit else R.string.unlock_submit,
              ),
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }

        if (
          !uiState.vaultDamaged &&
          uiState.vaultSecurityMode == SecurityMode.STANDARD &&
          !isRecovery &&
          uiState.canUseBiometric &&
          !uiState.passphraseReminderDue
        ) {
          OutlinedButton(
            onClick = onFingerprintUnlockClick,
            enabled = !uiState.isWorking && uiState.cooldownSeconds == 0,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 52.dp)
              .testTag("unlock_fingerprint_button"),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
            colors = ButtonDefaults.outlinedButtonColors(
              contentColor = MaterialTheme.colorScheme.secondary,
            ),
          ) {
            Icon(
              imageVector = Icons.Outlined.Fingerprint,
              contentDescription = null,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.size(8.dp))
            Text(
              text = stringResource(R.string.unlock_fingerprint_button),
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }

        if (!uiState.vaultDamaged) {
          OutlinedButton(
            onClick = {
              onSwitchMode(if (isRecovery) UnlockMode.PASSPHRASE else UnlockMode.RECOVERY_CODE)
            },
            enabled = !uiState.isWorking,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 52.dp)
              .testTag("unlock_switch_mode_button"),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(
              contentColor = MaterialTheme.colorScheme.primary,
            ),
          ) {
            Text(
              text = stringResource(
                if (isRecovery) R.string.unlock_use_passphrase else R.string.unlock_use_recovery,
              ),
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }

        if (showSwitchVault) {
          TextButton(
            onClick = onSwitchVaultClick,
            enabled = !uiState.isWorking,
            modifier = Modifier
              .align(Alignment.CenterHorizontally)
              .heightIn(min = 48.dp)
              .testTag("unlock_switch_vault_button"),
          ) {
            Text(
              text = stringResource(R.string.action_switch_vault),
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }

        if (showAddAnotherVault) {
          TextButton(
            onClick = onAddAnotherVaultClick,
            enabled = !uiState.isWorking,
            modifier = Modifier
              .align(Alignment.CenterHorizontally)
              .heightIn(min = 48.dp)
              .testTag("unlock_add_another_vault_button"),
          ) {
            Text(
              text = stringResource(R.string.action_add_another_vault),
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }

        if (!uiState.vaultExists) {
          TextButton(
            onClick = onGoToCreateVault,
            modifier = Modifier
              .align(Alignment.CenterHorizontally)
              .heightIn(min = 48.dp)
              .testTag("unlock_create_vault_button"),
          ) {
            Text(
              text = stringResource(R.string.unlock_go_create),
              style = MaterialTheme.typography.labelLarge,
            )
          }
        }
      }
    }
  }

  if (showRemoveUnfinishedDialog) {
    RemoveUnfinishedSetupDialog(
      onDismiss = onDismissRemoveUnfinishedSetup,
      onConfirm = onConfirmRemoveUnfinishedSetup,
      confirmTestTag = "unlock_confirm_remove_unfinished_button",
    )
  }
}
