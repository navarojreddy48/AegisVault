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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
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
import com.aegisvault.app.ui.components.AegisBrandMark
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.InterfaceScaffoldNotice
import com.aegisvault.app.ui.components.OfflineBadge

@Composable
fun WelcomeScreen(
  onCreateVaultClick: () -> Unit,
  onUnlockClick: () -> Unit,
  onRestoreBackupClick: () -> Unit,
) {
  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        modifier = Modifier
          .widthIn(max = 560.dp)
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            EyebrowLabel(text = stringResource(R.string.welcome_eyebrow))
            OfflineBadge()
          }

          Spacer(modifier = Modifier.height(12.dp))

          AegisBrandMark(size = 84.dp)

          Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
              text = stringResource(R.string.welcome_title),
              style = MaterialTheme.typography.displaySmall,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = stringResource(R.string.welcome_subtitle),
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          InterfaceScaffoldNotice()
        }

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 32.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Button(
            onClick = onCreateVaultClick,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 56.dp)
              .testTag("welcome_create_vault_button"),
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
          ) {
            Text(
              text = stringResource(R.string.welcome_create_vault),
              style = MaterialTheme.typography.labelLarge,
            )
          }

          OutlinedButton(
            onClick = onUnlockClick,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 56.dp)
              .testTag("welcome_unlock_vault_button"),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(
              contentColor = MaterialTheme.colorScheme.primary,
            ),
          ) {
            Text(
              text = stringResource(R.string.welcome_unlock_vault),
              style = MaterialTheme.typography.labelLarge,
            )
          }

          OutlinedButton(
            onClick = onRestoreBackupClick,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 52.dp)
              .testTag("welcome_restore_backup_button"),
            shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            colors = ButtonDefaults.outlinedButtonColors(
              contentColor = MaterialTheme.colorScheme.secondary,
            ),
          ) {
            Text(
              text = stringResource(R.string.welcome_restore_backup),
              style = MaterialTheme.typography.labelLarge,
            )
          }

          HorizontalDivider(
            modifier = Modifier.padding(top = 12.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
          )

          Text(
            text = stringResource(R.string.welcome_architecture_note),
            modifier = Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}
