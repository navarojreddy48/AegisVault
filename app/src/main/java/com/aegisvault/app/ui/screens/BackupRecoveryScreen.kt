package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Key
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassDialogSurfaceModifier
import com.aegisvault.app.ui.components.GlassIconTile
import com.aegisvault.app.ui.components.GlassTextField
import com.aegisvault.app.ui.components.SectionCard
import com.aegisvault.app.ui.components.aegisGlassBorderStroke
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisTypeImage
import com.aegisvault.app.ui.theme.AegisTypeNote
import com.aegisvault.app.ui.theme.AegisTypeText
import com.aegisvault.app.ui.viewmodel.BackupRecoveryUiState
import com.aegisvault.app.ui.viewmodel.RotateRecoveryStep
import com.aegisvault.app.ui.viewmodel.TestRestoreStep
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupRecoveryScreen(
  uiState: BackupRecoveryUiState,
  vaultLabel: String? = null,
  onNavigateBack: () -> Unit,
  onLockVault: () -> Unit,
  onCreateBackupClick: () -> Unit,
  onCancelBackupClick: () -> Unit,
  onBackupHealthyItems: () -> Unit = {},
  onDismissDamagedBackup: () -> Unit = {},
  onCheckHealthClick: () -> Unit = {},
  onTestRestoreClick: () -> Unit,
  onTestRecoveryInputChange: (String) -> Unit,
  onToggleShowTestRecovery: () -> Unit,
  onSubmitTestRestore: () -> Unit,
  onDismissTestRestoreDialog: () -> Unit,
  onRotateRecoveryClick: () -> Unit,
  onRotatePassphraseChange: (String) -> Unit,
  onToggleShowRotatePassphrase: () -> Unit,
  onSubmitRotateReauth: () -> Unit,
  onProceedToRotateVerify: () -> Unit,
  onReturnToRotateDisplay: () -> Unit,
  onRotateChallengeChange: (Int, String) -> Unit,
  onVerifyRotateAndFinish: () -> Unit,
  onDismissRotateDialog: () -> Unit,
  splitRecovery: (@Composable () -> Unit)? = null,
) {
  val dateFormatter = remember {
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
  }
  val blockBack = uiState.rotateStep == RotateRecoveryStep.DISPLAY_CODE ||
    uiState.rotateStep == RotateRecoveryStep.VERIFY_GROUPS

  BackHandler(enabled = blockBack) { /* User must confirm 3 groups before dismissing new recovery code. */ }

  val topTitle = vaultLabel?.let { stringResource(R.string.backup_title_vault, it) }
    ?: stringResource(R.string.backup_title)

  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = topTitle,
          onNavigateBack = if (blockBack || uiState.isCreatingBackup) null else onNavigateBack,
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
            .widthIn(max = 640.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
          verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
          EyebrowLabel(text = stringResource(R.string.backup_eyebrow))

          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = stringResource(R.string.backup_headline),
              style = MaterialTheme.typography.headlineMedium,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = stringResource(R.string.backup_description),
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          // 1. Create encrypted backup
          GlassCard(contentPadding = PaddingValues(18.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                GlassIconTile(
                  icon = Icons.Outlined.Backup,
                  tint = AegisTypeImage,
                  size = 44.dp,
                  iconSize = 22.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = stringResource(R.string.backup_create_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  Text(
                    text = stringResource(R.string.backup_create_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }

              if (vaultLabel != null) {
                Text(
                  text = stringResource(R.string.backup_only_open_vault_note, vaultLabel),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.secondary,
                  modifier = Modifier.testTag("backup_open_vault_note"),
                )
              }

              if (uiState.isCreatingBackup) {
                val progress = uiState.backupProgress
                val total = progress?.totalObjects ?: 0
                val done = progress?.completedObjects ?: 0
                val label = if (progress?.isVerifying == true) {
                  stringResource(R.string.backup_create_progress_verifying, done, total)
                } else {
                  stringResource(R.string.backup_create_progress_writing, done, total)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                  Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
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
                  Text(
                    text = stringResource(R.string.backup_create_warning_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  GlassButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = onCancelBackupClick,
                    isPrimary = false,
                    minHeight = 48.dp,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "backup_cancel_button",
                  )
                }
              } else {
                uiState.backupStatusRes?.let { statusRes ->
                  val text = if (uiState.backupPreview != null) {
                    stringResource(
                      statusRes,
                      uiState.backupPreview.itemCount,
                      dateFormatter.format(Date(uiState.backupPreview.createdAtEpochMs)),
                    )
                  } else {
                    stringResource(statusRes)
                  }
                  StatusBanner(text = text, isError = uiState.backupStatusIsError)
                  uiState.backupPreview?.skippedNames?.takeIf { it.isNotEmpty() }?.let { DamagedNamesText(it) }
                }

                GlassButton(
                  text = stringResource(R.string.backup_create_action),
                  onClick = onCreateBackupClick,
                  isPrimary = true,
                  enabled = uiState.testRestoreStep == TestRestoreStep.NONE && !uiState.isCheckingHealth,
                  leadingIcon = Icons.Outlined.Backup,
                  minHeight = 52.dp,
                  modifier = Modifier.fillMaxWidth(),
                  testTag = "backup_create_button",
                )
              }
            }
          }

          // 2. Test restore (writes nothing)
          GlassCard(contentPadding = PaddingValues(18.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                GlassIconTile(
                  icon = Icons.AutoMirrored.Outlined.FactCheck,
                  tint = AegisTypeText,
                  size = 44.dp,
                  iconSize = 22.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = stringResource(R.string.backup_test_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  Text(
                    text = stringResource(R.string.backup_test_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }

              val lastDateText = uiState.lastTestRestoreEpochMs?.let { ts ->
                stringResource(R.string.backup_test_last_date, dateFormatter.format(Date(ts)))
              } ?: stringResource(R.string.backup_test_last_never)
              Text(
                text = lastDateText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("backup_last_test_date"),
              )

              if (uiState.testRestoreSucceeded && uiState.testRestorePreview != null) {
                StatusBanner(
                  text = stringResource(
                    R.string.backup_test_success,
                    uiState.testRestorePreview.itemCount,
                    dateFormatter.format(Date(uiState.testRestorePreview.createdAtEpochMs)),
                  ),
                  isError = false,
                )
                Text(
                  text = stringResource(R.string.backup_freshness_note),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              } else if (uiState.testRestoreOtherVault && uiState.testRestoreErrorRes != null) {
                StatusBanner(
                  text = stringResource(uiState.testRestoreErrorRes),
                  isError = true,
                )
              }

              GlassButton(
                text = stringResource(R.string.backup_test_action),
                onClick = onTestRestoreClick,
                isPrimary = false,
                enabled = !uiState.isCreatingBackup,
                minHeight = 48.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "backup_test_restore_button",
              )
            }
          }

          // Vault health check (changes nothing)
          GlassCard(contentPadding = PaddingValues(18.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
              Text(
                text = stringResource(R.string.health_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = stringResource(R.string.health_sub),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              if (uiState.isCheckingHealth) {
                Text(
                  text = stringResource(R.string.health_progress, uiState.healthDone, uiState.healthTotal),
                  style = MaterialTheme.typography.bodySmall,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
              }
              uiState.healthErrorRes?.let { StatusBanner(text = stringResource(it), isError = true) }
              uiState.healthReport?.let { report ->
                if (report.damagedNames.isEmpty()) {
                  StatusBanner(text = stringResource(R.string.health_good, report.itemCount), isError = false)
                } else {
                  StatusBanner(
                    text = stringResource(R.string.health_damaged, report.damagedNames.size, report.itemCount),
                    isError = true,
                  )
                  DamagedNamesText(report.damagedNames)
                }
                if (report.recoveryPartInDoubt) {
                  StatusBanner(text = stringResource(R.string.health_recovery_part), isError = true)
                }
              }
              GlassButton(
                text = stringResource(R.string.health_action),
                onClick = onCheckHealthClick,
                isPrimary = false,
                enabled = !uiState.isCreatingBackup && !uiState.isCheckingHealth,
                minHeight = 48.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "health_check_button",
              )
            }
          }

          // 3. New recovery code (passphrase required)
          GlassCard(contentPadding = PaddingValues(18.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                GlassIconTile(
                  icon = Icons.Outlined.Key,
                  tint = AegisTypeNote,
                  size = 44.dp,
                  iconSize = 22.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = stringResource(R.string.backup_rotate_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  Text(
                    text = stringResource(R.string.backup_rotate_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }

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
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp),
                  )
                  Text(
                    text = stringResource(R.string.backup_rotate_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                  )
                }
              }

              if (uiState.rotateSuccessMessage) {
                StatusBanner(
                  text = stringResource(R.string.backup_rotate_success),
                  isError = false,
                )
              }

              GlassButton(
                text = stringResource(R.string.backup_rotate_action),
                onClick = onRotateRecoveryClick,
                isPrimary = false,
                enabled = !uiState.isCreatingBackup,
                minHeight = 48.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "backup_rotate_recovery_button",
              )
            }
          }

          splitRecovery?.invoke()

          SectionCard {
            DetailRow(
              icon = Icons.Outlined.CloudOff,
              title = stringResource(R.string.backup_item_autobackup_title),
              subtitle = stringResource(R.string.backup_item_autobackup_body),
              showDivider = false,
            )
          }
        }
      }
    }
  }

  if (uiState.damagedNames.isNotEmpty()) {
    DamagedItemsDialog(
      title = stringResource(R.string.damaged_backup_title),
      body = stringResource(R.string.damaged_backup_body),
      names = uiState.damagedNames,
      confirmLabel = stringResource(R.string.damaged_backup_action, uiState.healthyCount),
      onConfirm = onBackupHealthyItems,
      onDismiss = onDismissDamagedBackup,
    )
  }

  // Test restore dialog
  if (uiState.testRestoreStep != TestRestoreStep.NONE) {
    val isVerifying = uiState.testRestoreStep == TestRestoreStep.VERIFYING
    AlertDialog(
      onDismissRequest = onDismissTestRestoreDialog,
      modifier = GlassDialogSurfaceModifier(),
      containerColor = AegisDialogSurface,
      shape = AegisCardShape,
      title = {
        Text(
          text = stringResource(R.string.backup_test_dialog_title),
          style = MaterialTheme.typography.titleLarge,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          if (isVerifying) {
            val progress = uiState.testRestoreProgress
            Text(
              text = stringResource(
                R.string.backup_test_progress,
                progress?.completedObjects ?: 0,
                progress?.totalObjects ?: 0,
              ),
              style = MaterialTheme.typography.bodyMedium,
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
          } else {
            Text(
              text = stringResource(R.string.backup_test_dialog_body),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GlassTextField(
              value = uiState.testRecoveryInput,
              onValueChange = onTestRecoveryInputChange,
              singleLine = false,
              maxLines = 2,
              label = { Text(stringResource(R.string.restore_recovery_label)) },
              visualTransformation = if (uiState.showTestRecoveryInput) {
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
                IconButton(onClick = onToggleShowTestRecovery) {
                  Icon(
                    imageVector = if (uiState.showTestRecoveryInput) {
                      Icons.Outlined.VisibilityOff
                    } else {
                      Icons.Outlined.Visibility
                    },
                    contentDescription = stringResource(
                      if (uiState.showTestRecoveryInput) R.string.action_hide_passphrase else R.string.action_show_passphrase,
                    ),
                  )
                }
              },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("test_restore_recovery_input"),
            )
            uiState.testRestoreErrorRes?.let { errRes ->
              Text(
                text = stringResource(errRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
              )
            }
            if (uiState.testDamagedNames.isNotEmpty()) {
              DamagedNamesText(uiState.testDamagedNames)
              Text(
                text = stringResource(R.string.backup_test_healthy_left, uiState.testHealthyCount),
                style = MaterialTheme.typography.bodySmall,
              )
            }
          }
        }
      },
      confirmButton = {
        if (!isVerifying) {
          Button(
            onClick = onSubmitTestRestore,
            enabled = uiState.testRecoveryInput.isNotBlank(),
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("test_restore_submit_button"),
          ) {
            Text(text = stringResource(R.string.backup_test_dialog_action))
          }
        }
      },
      dismissButton = {
        TextButton(
          onClick = onDismissTestRestoreDialog,
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(text = stringResource(R.string.action_cancel))
        }
      },
    )
  }

  // Rotate recovery code dialogs
  when (uiState.rotateStep) {
    RotateRecoveryStep.NONE -> Unit

    RotateRecoveryStep.REAUTH -> {
      AlertDialog(
        onDismissRequest = onDismissRotateDialog,
        modifier = GlassDialogSurfaceModifier(),
        containerColor = AegisDialogSurface,
        shape = AegisCardShape,
        title = { Text(stringResource(R.string.backup_rotate_reauth_title)) },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = stringResource(R.string.backup_rotate_reauth_body),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            GlassTextField(
              value = uiState.rotatePassphraseInput,
              onValueChange = onRotatePassphraseChange,
              enabled = !uiState.isRotating,
              singleLine = true,
              label = { Text(stringResource(R.string.unlock_passphrase_label)) },
              visualTransformation = if (uiState.showRotatePassphrase) {
                VisualTransformation.None
              } else {
                PasswordVisualTransformation()
              },
              keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                autoCorrectEnabled = false,
              ),
              trailingIcon = {
                IconButton(onClick = onToggleShowRotatePassphrase) {
                  Icon(
                    imageVector = if (uiState.showRotatePassphrase) {
                      Icons.Outlined.VisibilityOff
                    } else {
                      Icons.Outlined.Visibility
                    },
                    contentDescription = stringResource(
                      if (uiState.showRotatePassphrase) R.string.action_hide_passphrase else R.string.action_show_passphrase,
                    ),
                  )
                }
              },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("rotate_recovery_passphrase_input"),
            )
            uiState.rotateErrorRes?.let { errRes ->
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
            onClick = onSubmitRotateReauth,
            enabled = !uiState.isRotating && uiState.rotatePassphraseInput.isNotEmpty(),
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("rotate_recovery_reauth_submit"),
          ) {
            if (uiState.isRotating) {
              CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
              )
            } else {
              Text(text = stringResource(R.string.backup_rotate_action))
            }
          }
        },
        dismissButton = {
          TextButton(
            onClick = onDismissRotateDialog,
            enabled = !uiState.isRotating,
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(text = stringResource(R.string.action_cancel))
          }
        },
      )
    }

    RotateRecoveryStep.DISPLAY_CODE -> {
      AlertDialog(
        onDismissRequest = {},
        modifier = GlassDialogSurfaceModifier(),
        containerColor = AegisDialogSurface,
        shape = AegisCardShape,
        title = { Text(stringResource(R.string.backup_rotate_display_title)) },
        text = {
          DisableSelection {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
              Text(
                text = stringResource(R.string.backup_rotate_display_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              // 9 groups of 4 displayed without SelectionContainer or Copy button.
              Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                uiState.newRecoveryGroups.chunked(3).forEachIndexed { rowIdx, row ->
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    row.forEachIndexed { colIdx, group ->
                      val num = rowIdx * 3 + colIdx + 1
                      Surface(
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = aegisGlassBorderStroke(),
                      ) {
                        Column(
                          modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                          horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                          Text(
                            text = num.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                          )
                          Text(
                            text = group,
                            style = MaterialTheme.typography.titleSmall.copy(
                              fontFamily = MaterialTheme.typography.labelMedium.fontFamily,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                          )
                        }
                      }
                    }
                  }
                }
              }
              Text(
                text = stringResource(R.string.backup_rotate_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
              )
            }
          }
        },
        confirmButton = {
          Button(
            onClick = onProceedToRotateVerify,
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("rotate_recovery_written_down_button"),
          ) {
            Text(text = stringResource(R.string.recovery_display_confirm))
          }
        },
      )
    }

    RotateRecoveryStep.VERIFY_GROUPS -> {
      AlertDialog(
        onDismissRequest = {},
        modifier = GlassDialogSurfaceModifier(),
        containerColor = AegisDialogSurface,
        shape = AegisCardShape,
        title = { Text(stringResource(R.string.backup_rotate_verify_title)) },
        text = {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = stringResource(R.string.backup_rotate_verify_body),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            uiState.challengeGroupIndices.forEachIndexed { pos, groupIdx ->
              GlassTextField(
                value = uiState.challengeInputs.getOrElse(pos) { "" },
                onValueChange = { onRotateChallengeChange(pos, it) },
                singleLine = true,
                label = { Text(stringResource(R.string.recovery_verify_group_label, groupIdx + 1)) },
                keyboardOptions = KeyboardOptions(
                  keyboardType = KeyboardType.Password,
                  autoCorrectEnabled = false,
                  capitalization = KeyboardCapitalization.Characters,
                ),
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("rotate_recovery_verify_input_$pos"),
              )
            }
            uiState.rotateErrorRes?.let { errRes ->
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
            onClick = onVerifyRotateAndFinish,
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("rotate_recovery_verify_submit"),
          ) {
            Text(text = stringResource(R.string.unlock_recovery_submit))
          }
        },
        dismissButton = {
          TextButton(
            onClick = onReturnToRotateDisplay,
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(text = stringResource(R.string.recovery_verify_show_again))
          }
        },
      )
    }
  }
}

@Composable
private fun StatusBanner(text: String, isError: Boolean) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.small,
    color = if (isError) {
      MaterialTheme.colorScheme.errorContainer
    } else {
      MaterialTheme.colorScheme.secondaryContainer
    },
    border = if (isError) {
      BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
    } else {
      aegisGlassBorderStroke()
    },
  ) {
    Row(
      modifier = Modifier.padding(12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = if (isError) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle,
        contentDescription = null,
        tint = if (isError) {
          MaterialTheme.colorScheme.onErrorContainer
        } else {
          MaterialTheme.colorScheme.onSecondaryContainer
        },
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) {
          MaterialTheme.colorScheme.onErrorContainer
        } else {
          MaterialTheme.colorScheme.onSecondaryContainer
        },
        modifier = Modifier.weight(1f),
      )
    }
  }
}

/** Lists the first few names, so that a badly damaged vault cannot fill the screen. */
@Composable
internal fun DamagedNamesText(names: List<String>) {
  val shown = names.take(MAX_DAMAGED_NAMES).joinToString("\n") { "• $it" }
  val more = names.size - MAX_DAMAGED_NAMES
  Text(
    text = if (more > 0) shown + "\n" + stringResource(R.string.damaged_more, more) else shown,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

private const val MAX_DAMAGED_NAMES = 8

@Composable
internal fun DamagedItemsDialog(
  title: String,
  body: String,
  names: List<String>,
  confirmLabel: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    modifier = GlassDialogSurfaceModifier(),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    title = { Text(text = title, style = MaterialTheme.typography.titleLarge) },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Text(text = body, style = MaterialTheme.typography.bodyMedium)
        DamagedNamesText(names)
      }
    },
    confirmButton = {
      Button(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp).testTag("damaged_continue_button")) {
        Text(confirmLabel)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.action_cancel))
      }
    },
  )
}
