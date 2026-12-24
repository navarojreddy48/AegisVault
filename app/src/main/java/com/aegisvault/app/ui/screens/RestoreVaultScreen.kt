package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.SectionCard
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
  onGoToUnlock: () -> Unit,
) {
  val dateFormatter = remember {
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
  }
  val isRestoring = uiState.step == RestoreStep.RESTORING
  BackHandler(enabled = !isRestoring) {
    onNavigateBack()
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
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
          SectionCard {
            Column(
              modifier = Modifier.padding(20.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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
              Button(
                onClick = onGoToUnlock,
                modifier = Modifier
                  .fillMaxWidth()
                  .heightIn(min = 48.dp)
                  .testTag("restore_existing_go_unlock_button"),
              ) {
                Text(text = stringResource(R.string.restore_go_unlock))
              }
            }
          }
        } else {
          when (uiState.step) {
            RestoreStep.PICK_FILE -> {
              SectionCard {
                Column(
                  modifier = Modifier.padding(20.dp),
                  verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                  uiState.errorRes?.let { errRes ->
                    RestoreErrorBanner(stringResource(errRes))
                  }
                  Button(
                    onClick = onPickBackupFile,
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 52.dp)
                      .testTag("restore_pick_file_button"),
                    shape = MaterialTheme.shapes.medium,
                  ) {
                    Icon(
                      imageVector = Icons.Outlined.FileOpen,
                      contentDescription = null,
                      modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = stringResource(R.string.restore_pick_file))
                  }
                }
              }
            }

            RestoreStep.ENTER_RECOVERY_CODE -> {
              SectionCard {
                Column(
                  modifier = Modifier.padding(20.dp),
                  verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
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

                  OutlinedTextField(
                    value = uiState.recoveryCodeInput,
                    onValueChange = onRecoveryCodeChange,
                    enabled = !uiState.isInspecting,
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

                  uiState.errorRes?.let { errRes ->
                    RestoreErrorBanner(stringResource(errRes))
                  }

                  Button(
                    onClick = onInspectBackup,
                    enabled = !uiState.isInspecting && uiState.recoveryCodeInput.isNotBlank(),
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 52.dp)
                      .testTag("restore_inspect_button"),
                    shape = MaterialTheme.shapes.medium,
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

                  OutlinedButton(
                    onClick = onPickBackupFile,
                    enabled = !uiState.isInspecting,
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 48.dp),
                  ) {
                    Text(text = stringResource(R.string.restore_change_file))
                  }
                }
              }
            }

            RestoreStep.REVIEW_BACKUP -> {
              val preview = uiState.preview
              SectionCard {
                Column(
                  modifier = Modifier.padding(20.dp),
                  verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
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

                  Button(
                    onClick = onProceedToPassphrase,
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 52.dp)
                      .testTag("restore_continue_passphrase_button"),
                  ) {
                    Text(text = stringResource(R.string.restore_continue_passphrase))
                  }

                  OutlinedButton(
                    onClick = { onBackToStep(RestoreStep.ENTER_RECOVERY_CODE) },
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 48.dp),
                  ) {
                    Text(text = stringResource(R.string.restore_back))
                  }
                }
              }
            }

            RestoreStep.SET_PASSPHRASE -> {
              SectionCard {
                Column(
                  modifier = Modifier.padding(20.dp),
                  verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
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

                  OutlinedTextField(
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
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }

                  OutlinedTextField(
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

                  Button(
                    onClick = onStartRestore,
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 52.dp)
                      .testTag("restore_start_button"),
                  ) {
                    Text(text = stringResource(R.string.restore_start_action))
                  }

                  OutlinedButton(
                    onClick = { onBackToStep(RestoreStep.REVIEW_BACKUP) },
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 48.dp),
                  ) {
                    Text(text = stringResource(R.string.restore_back))
                  }
                }
              }
            }

            RestoreStep.RESTORING -> {
              val progress = uiState.restoreProgress
              val total = progress?.totalObjects ?: 0
              val done = progress?.completedObjects ?: 0
              SectionCard {
                Column(
                  modifier = Modifier.padding(24.dp),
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
              SectionCard {
                Column(
                  modifier = Modifier.padding(24.dp),
                  verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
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
                    text = stringResource(R.string.restore_success_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  Button(
                    onClick = onGoToUnlock,
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 52.dp)
                      .testTag("restore_success_unlock_button"),
                    colors = ButtonDefaults.buttonColors(
                      containerColor = MaterialTheme.colorScheme.primary,
                      contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                  ) {
                    Text(text = stringResource(R.string.restore_go_unlock))
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (uiState.showFortressDowngradeDialog && !uiState.conversionBlockedStandardExists) {
    val blockConversionInTempDialog = uiState.fortressDialogIsTemporary && uiState.existingStandardVault
    AlertDialog(
      onDismissRequest = onDismissFortressDowngrade,
      containerColor = MaterialTheme.colorScheme.surface,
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
          OutlinedButton(
            onClick = onRetryFortressRestore,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .testTag("restore_fortress_downgrade_retry"),
          ) {
            Text(text = stringResource(R.string.restore_fortress_downgrade_retry))
          }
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
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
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
