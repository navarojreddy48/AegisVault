package com.aegisvault.app.ui.screens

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
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.runtime.remember
import com.aegisvault.app.R
import com.aegisvault.app.crypto.HardwareSecurityLevel
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.debug.DebugSettingsSection
import com.aegisvault.app.platform.BiometricAvailability
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.SectionCard
import com.aegisvault.app.ui.viewmodel.SecuritySettingsUiState
import com.aegisvault.app.vault.AutoLockTimeout
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SecuritySettingsScreen(
  uiState: SecuritySettingsUiState,
  vaultLabel: String? = null,
  onNavigateBack: () -> Unit,
  onSelectAutoLockTimeout: (AutoLockTimeout) -> Unit,
  onToggleBiometric: (Boolean) -> Unit,
  onBiometricPassphraseChange: (String) -> Unit,
  onToggleShowBiometricPassphrase: () -> Unit,
  onSubmitEnableBiometric: () -> Unit,
  onDismissEnableBiometric: () -> Unit,
  onToggleNoteAutosave: (Boolean) -> Unit,
  onOpenChangePassphrase: () -> Unit,
  onOpenBackupRecovery: () -> Unit,
  onOpenDebugSelfTest: () -> Unit = {},
  onLockVault: () -> Unit,
) {
  val topTitle = vaultLabel?.let { stringResource(R.string.settings_title_vault, it) }
    ?: stringResource(R.string.settings_title)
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
          .widthIn(max = 600.dp)
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {
        EyebrowLabel(text = stringResource(R.string.settings_eyebrow))

        Text(
          text = stringResource(R.string.settings_section_autolock),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          AutoLockTimeout.entries.forEach { timeout ->
            val selected = uiState.autoLockTimeout == timeout
            val labelRes = when (timeout) {
              AutoLockTimeout.ONE_MINUTE -> R.string.settings_autolock_1m
              AutoLockTimeout.TWO_MINUTES -> R.string.settings_autolock_2m
              AutoLockTimeout.FIVE_MINUTES -> R.string.settings_autolock_5m
            }
            FilterChip(
              selected = selected,
              onClick = { onSelectAutoLockTimeout(timeout) },
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("autolock_chip_${timeout.minutes}m"),
              shape = MaterialTheme.shapes.small,
              label = {
                Text(
                  text = stringResource(labelRes),
                  style = MaterialTheme.typography.labelLarge,
                )
              },
              border = FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = selected,
                borderColor = MaterialTheme.colorScheme.outlineVariant,
                selectedBorderColor = MaterialTheme.colorScheme.secondary,
              ),
              colors = FilterChipDefaults.filterChipColors(
                containerColor = MaterialTheme.colorScheme.surface,
                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
              ),
            )
          }
        }

        Text(
          text = stringResource(R.string.settings_autolock_note),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Text(
          text = stringResource(R.string.settings_section_controls),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )

        val isFortress = uiState.vaultSecurityMode == SecurityMode.HARDWARE_BOUND
        val biometricCanEnable = !isFortress &&
          uiState.biometricAvailability == BiometricAvailability.AVAILABLE && !uiState.biometricHardwareKeyFailed
        val biometricSubtitle = when {
          isFortress -> stringResource(R.string.settings_biometric_unavailable_fortress)
          uiState.biometricEnabled -> stringResource(R.string.settings_biometric_on)
          uiState.biometricHardwareKeyFailed -> stringResource(R.string.settings_biometric_unavailable_keystore)
          uiState.biometricAvailability == BiometricAvailability.NO_HARDWARE ->
            stringResource(R.string.settings_biometric_unavailable_no_hw)
          uiState.biometricAvailability == BiometricAvailability.NONE_ENROLLED ->
            stringResource(R.string.settings_biometric_unavailable_none_enrolled)
          uiState.biometricAvailability == BiometricAvailability.NOT_STRONG_ENOUGH ->
            stringResource(R.string.settings_biometric_unavailable_not_strong)
          else -> stringResource(R.string.settings_biometric_off)
        }

        SectionCard {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Outlined.Fingerprint,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.secondary,
              modifier = Modifier.size(22.dp),
            )
            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              Text(
                text = stringResource(R.string.settings_biometric_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = biometricSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = !isFortress && uiState.biometricEnabled,
              onCheckedChange = onToggleBiometric,
              enabled = !isFortress && uiState.isUnlocked && (uiState.biometricEnabled || biometricCanEnable),
              modifier = Modifier.testTag("settings_biometric_switch"),
            )
          }

          HorizontalDivider(
            modifier = Modifier.padding(start = 50.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
          )

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Outlined.EditNote,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.secondary,
              modifier = Modifier.size(22.dp),
            )
            Column(
              modifier = Modifier.weight(1f),
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              Text(
                text = stringResource(R.string.settings_note_autosave_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = stringResource(R.string.settings_note_autosave_sub),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
              checked = uiState.noteAutosaveEnabled,
              onCheckedChange = onToggleNoteAutosave,
              modifier = Modifier.testTag("settings_autosave_switch"),
            )
          }
        }

        uiState.biometricStatusRes?.let { statusRes ->
          Text(
            text = stringResource(statusRes),
            style = MaterialTheme.typography.bodySmall,
            color = if (uiState.biometricStatusIsError) {
              MaterialTheme.colorScheme.error
            } else {
              MaterialTheme.colorScheme.secondary
            },
          )
        }

        val dateFormatter = remember {
          DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
        }
        Text(
          text = stringResource(R.string.settings_section_vault_facts),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )
        SectionCard {
          DetailRow(
            icon = Icons.Outlined.Shield,
            title = stringResource(R.string.settings_fact_mode_title),
            subtitle = stringResource(
              if (isFortress) R.string.settings_fact_mode_fortress else R.string.settings_fact_mode_standard,
            ),
            showDivider = true,
          )
          DetailRow(
            icon = Icons.Outlined.Lock,
            title = stringResource(R.string.settings_fact_hw_title),
            subtitle = stringResource(
              when {
                uiState.measuredHardwareCheckFailed -> R.string.settings_fact_hw_could_not_check
                uiState.measuredHardwareLevel == HardwareSecurityLevel.STRONGBOX -> R.string.settings_fact_hw_strongbox
                uiState.measuredHardwareLevel == HardwareSecurityLevel.TEE -> R.string.settings_fact_hw_tee
                else -> R.string.settings_fact_hw_none
              },
            ),
            showDivider = true,
          )
          val argon2Text = if (uiState.argon2MemoryKiB != null &&
            uiState.argon2Iterations != null &&
            uiState.argon2Parallelism != null
          ) {
            stringResource(
              R.string.settings_fact_argon2_value,
              uiState.argon2MemoryKiB,
              uiState.argon2Iterations,
              uiState.argon2Parallelism,
            )
          } else {
            stringResource(R.string.settings_fact_argon2_unavailable)
          }
          DetailRow(
            icon = Icons.Outlined.Memory,
            title = stringResource(R.string.settings_fact_argon2_title),
            subtitle = argon2Text,
            showDivider = true,
          )
          DetailRow(
            icon = Icons.Outlined.Schedule,
            title = stringResource(R.string.settings_fact_autolock_title),
            subtitle = stringResource(R.string.settings_fact_autolock_value, uiState.autoLockTimeout.minutes),
            showDivider = true,
          )
          val lastBackupText = uiState.lastBackupTestEpochMs?.let { ts ->
            dateFormatter.format(Date(ts))
          } ?: stringResource(R.string.settings_fact_last_backup_test_never)
          DetailRow(
            icon = Icons.Outlined.VerifiedUser,
            title = stringResource(R.string.settings_fact_last_backup_test_title),
            subtitle = lastBackupText,
            showDivider = false,
          )
        }

        Text(
          text = stringResource(R.string.settings_section_runtime),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )

        val flagSecureDescription = if (uiState.flagSecureApplied) {
          stringResource(R.string.settings_flag_secure_active)
        } else {
          stringResource(R.string.settings_flag_secure_debug_emulator)
        }

        SectionCard {
          DetailRow(
            icon = Icons.Outlined.Screenshot,
            title = stringResource(R.string.settings_flag_secure_title),
            subtitle = flagSecureDescription,
            showDivider = true,
          )
          DetailRow(
            icon = Icons.Outlined.WifiOff,
            title = stringResource(R.string.settings_network_title),
            subtitle = stringResource(R.string.settings_network_value),
            showDivider = true,
          )
          DetailRow(
            icon = Icons.Outlined.CloudOff,
            title = stringResource(R.string.settings_backup_manifest_title),
            subtitle = stringResource(R.string.settings_backup_manifest_value),
            showDivider = false,
          )
        }

        Text(
          text = stringResource(R.string.settings_section_actions),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )

        SectionCard {
          if (uiState.isUnlocked) {
            DetailRow(
              icon = Icons.Outlined.Key,
              title = stringResource(R.string.settings_change_passphrase_title),
              subtitle = stringResource(R.string.settings_change_passphrase_sub),
              showDivider = true,
              onClick = onOpenChangePassphrase,
              testTag = "settings_change_passphrase_row",
            )
          }
          DetailRow(
            icon = Icons.Outlined.Backup,
            title = stringResource(R.string.dashboard_nav_backup),
            subtitle = stringResource(R.string.dashboard_nav_backup_sub),
            showDivider = false,
            onClick = onOpenBackupRecovery,
            testTag = "settings_open_backup_row",
          )
        }

        DebugSettingsSection(onNavigateToSelfTest = onOpenDebugSelfTest)

        OutlinedButton(
          onClick = onLockVault,
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag("settings_lock_vault_button"),
          shape = MaterialTheme.shapes.medium,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.primary,
          ),
        ) {
          Text(
            text = stringResource(R.string.action_lock_vault),
            style = MaterialTheme.typography.labelLarge,
          )
        }

        Text(
          text = stringResource(R.string.settings_disclosure),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(modifier = Modifier.height(8.dp))
      }
    }
  }

  if (uiState.showBiometricEnableDialog) {
    AlertDialog(
      onDismissRequest = onDismissEnableBiometric,
      containerColor = MaterialTheme.colorScheme.surface,
      title = {
        Text(
          text = stringResource(R.string.settings_biometric_enable_title),
          style = MaterialTheme.typography.titleLarge,
        )
      },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(
            text = stringResource(R.string.settings_biometric_tradeoff),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedTextField(
            value = uiState.biometricPassphraseInput,
            onValueChange = onBiometricPassphraseChange,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("settings_biometric_passphrase_input"),
            enabled = !uiState.isVerifyingBiometricPassphrase,
            singleLine = true,
            label = { Text(stringResource(R.string.settings_biometric_passphrase_label)) },
            visualTransformation = if (uiState.showBiometricPassphrase) {
              VisualTransformation.None
            } else {
              PasswordVisualTransformation()
            },
            keyboardOptions = KeyboardOptions(
              keyboardType = KeyboardType.Password,
              autoCorrectEnabled = false,
            ),
            trailingIcon = {
              IconButton(onClick = onToggleShowBiometricPassphrase) {
                Icon(
                  imageVector = if (uiState.showBiometricPassphrase) {
                    Icons.Outlined.VisibilityOff
                  } else {
                    Icons.Outlined.Visibility
                  },
                  contentDescription = stringResource(
                    if (uiState.showBiometricPassphrase) {
                      R.string.action_hide_passphrase
                    } else {
                      R.string.action_show_passphrase
                    },
                  ),
                )
              }
            },
          )
          uiState.biometricDialogErrorRes?.let { errRes ->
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
          onClick = onSubmitEnableBiometric,
          enabled = !uiState.isVerifyingBiometricPassphrase && uiState.biometricPassphraseInput.isNotEmpty(),
          modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("settings_biometric_enable_confirm"),
        ) {
          if (uiState.isVerifyingBiometricPassphrase) {
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp),
              strokeWidth = 2.dp,
              color = MaterialTheme.colorScheme.onPrimary,
            )
          } else {
            Text(stringResource(R.string.settings_biometric_continue))
          }
        }
      },
      dismissButton = {
        TextButton(
          onClick = onDismissEnableBiometric,
          enabled = !uiState.isVerifyingBiometricPassphrase,
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.settings_biometric_cancel))
        }
      },
    )
  }
}
