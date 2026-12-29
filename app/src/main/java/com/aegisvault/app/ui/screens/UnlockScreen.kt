package com.aegisvault.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisBrandMark
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassTextField
import com.aegisvault.app.ui.components.RemoveUnfinishedSetupDialog
import com.aegisvault.app.ui.components.ShareGrantActiveBanner
import com.aegisvault.app.ui.components.UnfinishedSetupCard
import com.aegisvault.app.ui.components.CombineRecoveryPartsButton
import androidx.compose.material.icons.outlined.CameraAlt
import com.aegisvault.app.ui.theme.AegisGlassFillHigh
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
  shareGrantActive: Boolean = false,
  onStopSharing: () -> Unit = {},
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
  /** Set only when Blackbox may take photos while locked. */
  onSnapClick: (() -> Unit)? = null,
) {
  val resolvedLabel = vaultLabel ?: stringResource(
    when {
      uiState.vaultDamaged -> R.string.vault_label_damaged
      uiState.vaultSecurityMode == SecurityMode.HARDWARE_BOUND -> R.string.vault_label_private
      else -> R.string.vault_label_everyday
    },
  )
  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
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
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          AegisBrandMark(size = 92.dp)

          EyebrowLabel(text = stringResource(R.string.unlock_eyebrow))

          if (shareGrantActive) {
            ShareGrantActiveBanner(onStopSharing = onStopSharing)
          }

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
              shape = MaterialTheme.shapes.large,
              color = MaterialTheme.colorScheme.errorContainer,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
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
          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = when {
                uiState.vaultDamaged -> stringResource(R.string.unlock_damaged_title)
                isRecovery -> stringResource(R.string.unlock_recovery_headline)
                else -> resolvedLabel
              },
              style = MaterialTheme.typography.headlineMedium,
              color = if (uiState.vaultDamaged) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground,
              textAlign = TextAlign.Center,
              modifier = Modifier.testTag("unlock_vault_label"),
            )
            if (!uiState.vaultDamaged && uiState.vaultSecurityMode == SecurityMode.HARDWARE_BOUND) {
              Text(
                text = stringResource(R.string.unlock_mode_fortress_badge),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("unlock_fortress_badge"),
              )
            }
            Text(
              text = when {
                uiState.vaultDamaged -> stringResource(R.string.unlock_damaged_body)
                isRecovery -> stringResource(R.string.unlock_recovery_description)
                else -> stringResource(R.string.unlock_description)
              },
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
          }

          GlassCard(
            contentPadding = PaddingValues(18.dp),
          ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
              val visualTransformation = if (isRecovery || uiState.showInput) {
                VisualTransformation.None
              } else {
                PasswordVisualTransformation()
              }

              GlassTextField(
                value = uiState.input,
                onValueChange = onInputChange,
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("unlock_input"),
                enabled = !uiState.vaultDamaged && !uiState.isWorking && uiState.cooldownSeconds == 0,
                singleLine = !isRecovery,
                maxLines = if (isRecovery) 2 else 1,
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
              )

              uiState.errorType?.let { error ->
                val msg = when (error) {
                  UnlockErrorType.CORRUPTED -> stringResource(R.string.unlock_error_corrupted)
                  UnlockErrorType.NEWER_VERSION -> stringResource(R.string.unlock_error_newer_version)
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

              GlassButton(
                onClick = onUnlockClick,
                isPrimary = true,
                enabled = !uiState.vaultDamaged && !uiState.isWorking && uiState.cooldownSeconds == 0 && uiState.input.isNotEmpty(),
                minHeight = 56.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "unlock_submit_button",
              ) {
                if (uiState.isWorking) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                  )
                  Spacer(modifier = Modifier.size(6.dp))
                  Text(text = stringResource(R.string.unlock_working))
                } else {
                  Text(
                    text = stringResource(
                      if (isRecovery) R.string.unlock_recovery_submit else R.string.unlock_submit,
                    ),
                  )
                }
              }
            }
          }

          if (
            !uiState.vaultDamaged &&
            uiState.vaultSecurityMode == SecurityMode.STANDARD &&
            !isRecovery &&
            uiState.canUseBiometric &&
            !uiState.passphraseReminderDue
          ) {
            val bioDesc = stringResource(R.string.unlock_fingerprint_button)
            val bioEnabled = !uiState.isWorking && uiState.cooldownSeconds == 0
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Surface(
                onClick = onFingerprintUnlockClick,
                enabled = bioEnabled,
                shape = CircleShape,
                color = if (bioEnabled) AegisGlassFillHigh else AegisGlassFillHigh.copy(alpha = 0.04f),
                border = BorderStroke(
                  1.dp,
                  if (bioEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
                ),
                modifier = Modifier
                  .size(68.dp)
                  .testTag("unlock_fingerprint_button")
                  .semantics {
                    contentDescription = bioDesc
                    role = Role.Button
                  },
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Icon(
                    imageVector = Icons.Outlined.Fingerprint,
                    contentDescription = null,
                    tint = if (bioEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(34.dp),
                  )
                }
              }
              Text(
                text = bioDesc,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
              )
            }
          }

          if (!uiState.vaultDamaged) {
            GlassButton(
              text = stringResource(
                if (isRecovery) R.string.unlock_use_passphrase else R.string.unlock_use_recovery,
              ),
              onClick = {
                onSwitchMode(if (isRecovery) UnlockMode.PASSPHRASE else UnlockMode.RECOVERY_CODE)
              },
              isPrimary = false,
              enabled = !uiState.isWorking,
              modifier = Modifier.fillMaxWidth(),
              testTag = "unlock_switch_mode_button",
            )
            if (isRecovery) {
              CombineRecoveryPartsButton(enabled = !uiState.isWorking && uiState.cooldownSeconds == 0, onCode = onInputChange)
            }
            if (onSnapClick != null) {
              GlassButton(
                text = stringResource(R.string.snap_title),
                onClick = onSnapClick,
                isPrimary = false,
                enabled = !uiState.isWorking,
                leadingIcon = Icons.Outlined.CameraAlt,
                modifier = Modifier.fillMaxWidth(),
                testTag = "unlock_snap_button",
              )
            }
          }

          Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            if (showSwitchVault) {
              TextButton(
                onClick = onSwitchVaultClick,
                enabled = !uiState.isWorking,
                modifier = Modifier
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

          Spacer(modifier = Modifier.height(8.dp))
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
