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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.debug.DebugSettingsSection
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.SectionCard
import com.aegisvault.app.ui.viewmodel.SecuritySettingsUiState
import com.aegisvault.app.vault.AutoLockTimeout

@Composable
fun SecuritySettingsScreen(
  uiState: SecuritySettingsUiState,
  onNavigateBack: () -> Unit,
  onSelectAutoLockTimeout: (AutoLockTimeout) -> Unit,
  onOpenChangePassphrase: () -> Unit,
  onOpenBackupRecovery: () -> Unit,
  onOpenDebugSelfTest: () -> Unit = {},
  onLockVault: () -> Unit,
) {
  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      AegisTopAppBar(
        title = stringResource(R.string.settings_title),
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
          text = stringResource(R.string.settings_section_planned),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )

        SectionCard {
          DetailRow(
            icon = Icons.Outlined.Fingerprint,
            title = stringResource(R.string.settings_planned_biometric_title),
            subtitle = stringResource(R.string.settings_planned_biometric_body),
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
}
