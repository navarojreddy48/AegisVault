package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.CombineRecoveryPartsButton
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassDialogSurfaceModifier
import com.aegisvault.app.ui.components.GlassTextField
import com.aegisvault.app.ui.components.PassphraseSuggestButton
import com.aegisvault.app.ui.components.aegisGlassBorderStroke
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.viewmodel.RestoreStep
import com.aegisvault.app.ui.viewmodel.RestoreVaultUiState
import com.aegisvault.app.vault.PassphraseStrength
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RestoreVaultScreen(
  uiState: RestoreVaultUiState,
  onNavigateBack: () -> Unit,
  onPickBackupFile: () -> Unit,
  onRecoveryCodeChange: (String) -> Unit,
  onToggleShowRecoveryCode: () -> Unit,
  onInspectBackup: () -> Unit,
  onProceedToPassphrase: () -> Unit,
  onBackToStep: (RestoreStep) -> Unit,
  onNewPassphraseChange: (String) -> Unit,
  onConfirmPassphraseChange: (String) -> Unit,
  onToggleShowPassphrase: () -> Unit,
  onStartRestore: () -> Unit,
  onConfirmFortressDowngrade: () -> Unit = {},
  onRetryFortressRestore: () -> Unit = {},
  onDismissFortressDowngrade: () -> Unit = {},
  onRestoreHealthyItems: () -> Unit = {},
  onDismissDamagedRestore: () -> Unit = {},
  onGoToUnlock: () -> Unit,
) {
  val dateFormatter = remember {
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
  }
  val isRestoring = uiState.step == RestoreStep.RESTORING
  BackHandler(enabled = !isRestoring) {
    onNavigateBack()
  }

  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = stringResource(R.string.restore_title),
          onNavigateBack = if (isRestoring) null else onNavigateBack,
        )
      },
    ) { innerPadding ->
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
          .consumeWindowInsets(innerPadding),
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          modifier = Modifier
            .widthIn(max = 580.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
          verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
          EyebrowLabel(text = stringResource(R.string.restore_eyebrow))

          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = stringResource(R.string.restore_headline),
              style = MaterialTheme.typography.headlineMedium,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = stringResource(R.string.restore_description),
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          if (uiState.vaultAlreadyExists) {
            GlassCard(contentPadding = PaddingValues(20.dp)) {
              Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                  )
                  Text(
                    text = stringResource(R.string.restore_exists_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.error,
                  )
                }
                Text(
                  text = stringResource(
                    if (uiState.isSecondVault) R.string.restore_error_slots_full else R.string.restore_exists_body,
                  ),
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GlassButton(
                  text = stringResource(R.string.restore_go_unlock),
                  onClick = onGoToUnlock,
                  isPrimary = true,
                  minHeight = 48.dp,
                  modifier = Modifier.fillMaxWidth(),
                  testTag = "restore_existing_go_unlock_button",
                )
              }
            }
          } else {
            when (uiState.step) {
              RestoreStep.PICK_FILE -> {
                GlassCard(contentPadding = PaddingValues(20.dp)) {
                  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    uiState.errorRes?.let { errRes ->
                      RestoreErrorBanner(stringResource(errRes))
                    }
                    GlassButton(
                      text = stringResource(R.string.restore_pick_file),
                      onClick = onPickBackupFile,
                      isPrimary = true,
                      leadingIcon = Icons.Outlined.FileOpen,
                      minHeight = 52.dp,
                      modifier = Modifier.fillMaxWidth(),
                      testTag = "restore_pick_file_button",
                    )
                  }
                }
              }

              RestoreStep.ENTER_RECOVERY_CODE -> {
                GlassCard(contentPadding = PaddingValues(20.dp)) {
                  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                      horizontalArrangement = Arrangement.spacedBy(8.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp),
                      )
                      Text(
                        text = stringResource(R.string.restore_file_selected),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                      )
                    }

                    GlassTextField(
                      value = uiState.recoveryCodeInput,
                      onValueChange = onRecoveryCodeChange,
                      enabled = !uiState.isInspecting,
                      singleLine = false,
                      maxLines = 2,
                      label = { Text(stringResource(R.string.restore_recovery_label)) },
                      visualTransformation = if (uiState.showRecoveryCode) {
                        VisualTransformation.None
                      } else {
                        PasswordVisualTransformation()
                      },
                      keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.Characters,
                      ),
                      trailingIcon = {
                        IconButton(onClick = onToggleShowRecoveryCode) {
                          Icon(
                            imageVector = if (uiState.showRecoveryCode) {
                              Icons.Outlined.VisibilityOff
                            } else {
                              Icons.Outlined.Visibility
                            },
                            contentDescription = stringResource(
                              if (uiState.showRecoveryCode) R.string.action_hide_passphrase else R.string.action_show_passphrase,
                            ),
                          )
                        }
                      },
                      modifier = Modifier
                        .fillMaxWidth()
                        .testTag("restore_recovery_input"),
                    )
                    CombineRecoveryPartsButton(enabled = !uiState.isInspecting, onCode = onRecoveryCodeChange)

                    uiState.errorRes?.let { errRes ->
                      RestoreErrorBanner(stringResource(errRes))
                    }

                    GlassButton(
                      onClick = onInspectBackup,
                      isPrimary = true,
                      enabled = !uiState.isInspecting && uiState.recoveryCodeInput.isNotBlank(),
                      minHeight = 52.dp,
                      modifier = Modifier.fillMaxWidth(),
                      testTag = "restore_inspect_button",
                    ) {
                      if (uiState.isInspecting) {
                        CircularProgressIndicator(
                          modifier = Modifier.size(18.dp),
                          strokeWidth = 2.dp,
                          color = MaterialTheme.colorScheme.onPrimary,
                        )
                      } else {
                        Text(text = stringResource(R.string.restore_inspect_action))
                      }
                    }

                    GlassButton(
                      text = stringResource(R.string.restore_change_file),
                      onClick = onPickBackupFile,
                      isPrimary = false,
                      enabled = !uiState.isInspecting,
                      minHeight = 48.dp,
                      modifier = Modifier.fillMaxWidth(),
                    )
                  }
                }
              }

              RestoreStep.REVIEW_BACKUP -> {
                val preview = uiState.preview
                GlassCard(contentPadding = PaddingValues(20.dp)) {
                  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                      text = stringResource(R.string.restore_review_title),
                      style = MaterialTheme.typography.titleLarge,
                      color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (preview != null) {
                      val backupTypeLabel = stringResource(
                        if (preview.securityMode == SecurityMode.HARDWARE_BOUND) {
                          R.string.vault_label_private
                        } else {
                          R.string.vault_label_everyday
                        },
                      )
                      Text(
                        text = stringResource(R.string.restore_backup_type_label, backupTypeLabel),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.testTag("restore_backup_type_label"),
                      )
                      if (uiState.isSecondVault) {
                        Text(
                          text = stringResource(R.string.restore_second_vault_note, backupTypeLabel),
                          style = MaterialTheme.typography.bodySmall,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                      }
                      if (preview.securityMode == SecurityMode.HARDWARE_BOUND) {
                        Text(
                          text = stringResource(R.string.restore_fortress_badge),
                          style = MaterialTheme.typography.labelLarge,
                          color = MaterialTheme.colorScheme.secondary,
                        )
                        Text(
                          text = stringResource(R.string.restore_fortress_recovery_note),
                          style = MaterialTheme.typography.bodySmall,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                      }
                      Text(
                        text = stringResource(
                          R.string.restore_review_date,
                          dateFormatter.format(Date(preview.createdAtEpochMs)),
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                      )
                      Text(
                        text = if (preview.itemCount == 1) {
                          stringResource(R.string.restore_review_items_one)
                        } else {
                          stringResource(R.string.restore_review_items_many, preview.itemCount)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }

                    Surface(
                      modifier = Modifier.fillMaxWidth(),
                      shape = MaterialTheme.shapes.small,
                      color = MaterialTheme.colorScheme.secondaryContainer,
                      border = aegisGlassBorderStroke(),
                    ) {
                      Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                      ) {
                        Icon(
                          imageVector = Icons.Outlined.Info,
                          contentDescription = null,
                          tint = MaterialTheme.colorScheme.onSecondaryContainer,
                          modifier = Modifier.size(18.dp),
                        )
                        Text(
                          text = stringResource(R.string.backup_freshness_note),
                          style = MaterialTheme.typography.bodySmall,
                          color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                      }
                    }

                    GlassButton(
                      text = stringResource(R.string.restore_continue_passphrase),
                      onClick = onProceedToPassphrase,
                      isPrimary = true,
                      minHeight = 52.dp,
                      modifier = Modifier.fillMaxWidth(),
                      testTag = "restore_continue_passphrase_button",
                    )

                    GlassButton(
                      text = stringResource(R.string.restore_back),
                      onClick = { onBackToStep(RestoreStep.ENTER_RECOVERY_CODE) },
                      isPrimary = false,
                      minHeight = 48.dp,
                      modifier = Modifier.fillMaxWidth(),
                    )
                  }
                }
              }

              RestoreStep.SET_PASSPHRASE -> {
                GlassCard(contentPadding = PaddingValues(20.dp)) {
                  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    uiState.preview?.let { preview ->
                      val backupTypeLabel = stringResource(
                        if (preview.securityMode == SecurityMode.HARDWARE_BOUND) {
                          R.string.vault_label_private
                        } else {
                          R.string.vault_label_everyday
                        },
                      )
                      Text(
                        text = stringResource(R.string.restore_backup_type_label, backupTypeLabel),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                      )
                    }
                    Text(
                      text = stringResource(R.string.restore_passphrase_title),
                      style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                      text = stringResource(R.string.restore_passphrase_body),
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    GlassTextField(
                      value = uiState.newPassphrase,
                      onValueChange = onNewPassphraseChange,
                      singleLine = true,
                      label = { Text(stringResource(R.string.change_passphrase_new_label)) },
                      visualTransformation = if (uiState.showPassphrase) {
                        VisualTransformation.None
                      } else {
                        PasswordVisualTransformation()
                      },
                      keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                      ),
                      trailingIcon = {
                        IconButton(onClick = onToggleShowPassphrase) {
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
                      modifier = Modifier
                        .fillMaxWidth()
                        .testTag("restore_new_passphrase_input"),
                    )

                    if (uiState.newPassphrase.isNotEmpty()) {
                      val strengthLabel = when (uiState.strength) {
                        PassphraseStrength.TOO_SHORT -> stringResource(R.string.create_vault_strength_short)
                        PassphraseStrength.COMMON_PASSWORD -> stringResource(R.string.create_vault_strength_common)
                        PassphraseStrength.MINIMUM_MET -> stringResource(R.string.create_vault_strength_min)
                        PassphraseStrength.GOOD -> stringResource(R.string.create_vault_strength_good)
                        PassphraseStrength.STRONG -> stringResource(R.string.create_vault_strength_strong)
                      }
                      Text(
                        text = strengthLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (uiState.strength == PassphraseStrength.MINIMUM_MET) {
                          MaterialTheme.colorScheme.error
                        } else {
                          MaterialTheme.colorScheme.onSurfaceVariant
                        },
                      )
                    }
                    PassphraseSuggestButton(onUse = onNewPassphraseChange)

                    GlassTextField(
                      value = uiState.confirmPassphrase,
                      onValueChange = onConfirmPassphraseChange,
                      singleLine = true,
                      label = { Text(stringResource(R.string.change_passphrase_confirm_label)) },
                      visualTransformation = if (uiState.showPassphrase) {
                        VisualTransformation.None
                      } else {
                        PasswordVisualTransformation()
                      },
                      keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                      ),
                      modifier = Modifier
                        .fillMaxWidth()
                        .testTag("restore_confirm_passphrase_input"),
                    )

                    uiState.errorRes?.let { errRes ->
                      RestoreErrorBanner(stringResource(errRes))
                    }

                    GlassButton(
                      text = stringResource(R.string.restore_start_action),
                      onClick = onStartRestore,
                      isPrimary = true,
                      minHeight = 52.dp,
                      modifier = Modifier.fillMaxWidth(),
                      testTag = "restore_start_button",
                    )

                    GlassButton(
                      text = stringResource(R.string.restore_back),
                      onClick = { onBackToStep(RestoreStep.REVIEW_BACKUP) },
                      isPrimary = false,
                      minHeight = 48.dp,
                      modifier = Modifier.fillMaxWidth(),
                    )
                  }
                }
              }

              RestoreStep.RESTORING -> {
                val progress = uiState.restoreProgress
                val total = progress?.totalObjects ?: 0
                val done = progress?.completedObjects ?: 0
                GlassCard(contentPadding = PaddingValues(24.dp)) {
                  Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                  ) {
                    Text(
                      text = stringResource(R.string.restore_in_progress, done, total),
                      style = MaterialTheme.typography.titleMedium,
                    )
                    if (total > 0) {
                      LinearProgressIndicator(
                        progress = { (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.secondary,
                      )
                    } else {
                      LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.secondary,
                      )
                    }
                  }
                }
              }

              RestoreStep.SUCCESS -> {
                GlassCard(contentPadding = PaddingValues(24.dp)) {
                  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                      horizontalArrangement = Arrangement.spacedBy(10.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(28.dp),
                      )
                      Text(
                        text = stringResource(R.string.restore_success_title),
                        style = MaterialTheme.typography.titleLarge,
                      )
                    }
                    uiState.preview?.let { preview ->
                      val backupTypeLabel = stringResource(
                        if (preview.securityMode == SecurityMode.HARDWARE_BOUND) {
                          R.string.vault_label_private
                        } else {
                          R.string.vault_label_everyday
                        },
                      )
                      Text(
                        text = stringResource(R.string.restore_backup_type_label, backupTypeLabel),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                      )
                    }
                    Text(
                      text = stringResource(
                        if (uiState.preview?.skippedNames.isNullOrEmpty()) {
                          R.string.restore_success_body
                        } else {
                          R.string.restore_success_incomplete
                        },
                      ),
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    uiState.preview?.skippedNames?.takeIf { it.isNotEmpty() }?.let { DamagedNamesText(it) }
                    GlassButton(
                      text = stringResource(R.string.restore_go_unlock),
                      onClick = onGoToUnlock,
                      isPrimary = true,
                      minHeight = 52.dp,
                      modifier = Modifier.fillMaxWidth(),
                      testTag = "restore_success_unlock_button",
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (uiState.damagedNames.isNotEmpty()) {
    DamagedItemsDialog(
      title = stringResource(R.string.damaged_restore_title),
      body = stringResource(R.string.damaged_restore_body),
      names = uiState.damagedNames,
      confirmLabel = stringResource(R.string.damaged_restore_action, uiState.healthyCount),
      onConfirm = onRestoreHealthyItems,
      onDismiss = onDismissDamagedRestore,
    )
  }

  if (uiState.showFortressDowngradeDialog && !uiState.conversionBlockedStandardExists) {
    val blockConversionInTempDialog = uiState.fortressDialogIsTemporary && uiState.existingStandardVault
    AlertDialog(
      onDismissRequest = onDismissFortressDowngrade,
      modifier = GlassDialogSurfaceModifier(),
      containerColor = AegisDialogSurface,
      shape = AegisCardShape,
      title = {
        Text(
          text = stringResource(
            if (uiState.fortressDialogIsTemporary) {
              R.string.restore_fortress_temporary_title
            } else {
              R.string.restore_fortress_downgrade_title
            },
          ),
          style = MaterialTheme.typography.titleLarge,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(
            text = stringResource(
              when {
                blockConversionInTempDialog -> R.string.restore_fortress_temporary_body_no_convert
                uiState.fortressDialogIsTemporary -> R.string.restore_fortress_downgrade_temporary_body
                else -> R.string.restore_fortress_downgrade_body
              },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          GlassButton(
            text = stringResource(R.string.restore_fortress_downgrade_retry),
            onClick = onRetryFortressRestore,
            isPrimary = false,
            minHeight = 48.dp,
            modifier = Modifier.fillMaxWidth(),
            testTag = "restore_fortress_downgrade_retry",
          )
        }
      },
      confirmButton = {
        if (!blockConversionInTempDialog) {
          Button(
            onClick = onConfirmFortressDowngrade,
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("restore_fortress_downgrade_confirm"),
          ) {
            Text(text = stringResource(R.string.restore_fortress_downgrade_confirm))
          }
        }
      },
      dismissButton = {
        TextButton(
          onClick = onDismissFortressDowngrade,
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(text = stringResource(R.string.action_cancel))
        }
      },
    )
  }
}

@Composable
private fun RestoreErrorBanner(text: String) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.small,
    color = MaterialTheme.colorScheme.errorContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = Icons.Outlined.ErrorOutline,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onErrorContainer,
      )
    }
  }
}
