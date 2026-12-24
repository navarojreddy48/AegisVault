package com.aegisvault.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisBrandMark
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.InterfaceScaffoldNotice
import com.aegisvault.app.ui.components.OfflineBadge
import com.aegisvault.app.ui.components.RemoveUnfinishedSetupDialog
import com.aegisvault.app.ui.components.UnfinishedSetupCard
import com.aegisvault.app.ui.theme.AegisGlassBorderBottom

@Composable
fun WelcomeScreen(
  hasUnfinishedSetup: Boolean = false,
  showRemoveUnfinishedDialog: Boolean = false,
  removeUnfinishedError: Boolean = false,
  onRequestRemoveUnfinishedSetup: () -> Unit = {},
  onDismissRemoveUnfinishedSetup: () -> Unit = {},
  onConfirmRemoveUnfinishedSetup: () -> Unit = {},
  onCreateVaultClick: () -> Unit,
  onUnlockClick: () -> Unit,
  onRestoreBackupClick: () -> Unit,
) {
  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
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
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              EyebrowLabel(
                text = stringResource(R.string.welcome_eyebrow),
                modifier = Modifier.weight(1f, fill = false),
              )
              Spacer(modifier = Modifier.widthIn(min = 8.dp))
              OfflineBadge()
            }

            Spacer(modifier = Modifier.height(8.dp))

            AegisBrandMark(size = 128.dp)

            Column(
              modifier = Modifier.fillMaxWidth(),
              verticalArrangement = Arrangement.spacedBy(10.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              Text(
                text = stringResource(R.string.welcome_title),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
              )
              Text(
                text = stringResource(R.string.welcome_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
              )
            }

            if (hasUnfinishedSetup) {
              UnfinishedSetupCard(
                removeUnfinishedError = removeUnfinishedError,
                onRequestRemoveUnfinishedSetup = onRequestRemoveUnfinishedSetup,
                cardTestTag = "welcome_unfinished_setup_card",
                buttonTestTag = "welcome_remove_unfinished_button",
              )
            }

            InterfaceScaffoldNotice()
          }

          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(top = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            GlassButton(
              text = stringResource(R.string.welcome_create_vault),
              onClick = onCreateVaultClick,
              isPrimary = true,
              minHeight = 56.dp,
              modifier = Modifier.fillMaxWidth(),
              testTag = "welcome_create_vault_button",
            )

            GlassButton(
              text = stringResource(R.string.welcome_restore_backup),
              onClick = onRestoreBackupClick,
              isPrimary = false,
              minHeight = 52.dp,
              modifier = Modifier.fillMaxWidth(),
              testTag = "welcome_restore_backup_button",
            )

            GlassButton(
              text = stringResource(R.string.welcome_unlock_vault),
              onClick = onUnlockClick,
              isPrimary = false,
              minHeight = 52.dp,
              modifier = Modifier.fillMaxWidth(),
              testTag = "welcome_unlock_vault_button",
            )

            HorizontalDivider(
              modifier = Modifier.padding(top = 8.dp),
              color = AegisGlassBorderBottom,
            )

            Text(
              text = stringResource(R.string.welcome_architecture_note),
              modifier = Modifier.padding(top = 4.dp),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
              text = stringResource(R.string.vault_stay_separate_note),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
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
      confirmTestTag = "welcome_confirm_remove_unfinished_button",
    )
  }
}
