package com.aegisvault.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisBrandMark
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassIconTile
import com.aegisvault.app.ui.components.OfflineBadge
import com.aegisvault.app.ui.components.RemoveUnfinishedSetupDialog
import com.aegisvault.app.ui.components.UnfinishedSetupCard
import com.aegisvault.app.ui.components.aegisGlassBorderStroke
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisGlassFillLow
import com.aegisvault.app.ui.theme.AegisGlassFillMid
import com.aegisvault.app.vault.VaultRegistrySnapshot
import com.aegisvault.app.vault.VaultSlot
import com.aegisvault.app.vault.VaultSlotInfo

@Composable
fun VaultChooserScreen(
  snapshot: VaultRegistrySnapshot,
  hasUnfinishedSetup: Boolean = false,
  showRemoveUnfinishedDialog: Boolean = false,
  removeUnfinishedError: Boolean = false,
  onRequestRemoveUnfinishedSetup: () -> Unit = {},
  onDismissRemoveUnfinishedSetup: () -> Unit = {},
  onConfirmRemoveUnfinishedSetup: () -> Unit = {},
  onSelectVault: (VaultSlot) -> Unit,
  onAddAnotherVault: () -> Unit,
  onRestoreBackup: () -> Unit,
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
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          modifier = Modifier
            .widthIn(max = 560.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
          verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            EyebrowLabel(
              text = stringResource(R.string.chooser_eyebrow),
              modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.widthIn(min = 8.dp))
            OfflineBadge()
          }

          AegisBrandMark(size = 80.dp)

          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = stringResource(R.string.chooser_headline),
              style = MaterialTheme.typography.headlineMedium,
              color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
              text = stringResource(R.string.chooser_visibility_note),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.testTag("chooser_visibility_note"),
            )
          }

          if (hasUnfinishedSetup || snapshot.unfinishedSlots.isNotEmpty()) {
            UnfinishedSetupCard(
              removeUnfinishedError = removeUnfinishedError,
              onRequestRemoveUnfinishedSetup = onRequestRemoveUnfinishedSetup,
              cardTestTag = "chooser_unfinished_setup_card",
              buttonTestTag = "chooser_remove_unfinished_button",
            )
          }

          Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            snapshot.existingVaults.forEach { info ->
              when (info) {
                is VaultSlotInfo.Valid -> {
                  val isPrivate = info.securityMode == SecurityMode.HARDWARE_BOUND
                  val label = stringResource(
                    if (isPrivate) R.string.vault_label_private else R.string.vault_label_everyday,
                  )
                  val desc = stringResource(
                    if (isPrivate) R.string.vault_label_private_desc else R.string.vault_label_everyday_desc,
                  )
                  Surface(
                    onClick = { onSelectVault(info.slot) },
                    modifier = Modifier
                      .fillMaxWidth()
                      .heightIn(min = 76.dp)
                      .testTag(
                        if (isPrivate) "chooser_open_private_vault" else "chooser_open_everyday_vault",
                      ),
                    shape = AegisCardShape,
                    color = AegisGlassFillMid,
                    border = aegisGlassBorderStroke(),
                  ) {
                    Row(
                      modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                      horizontalArrangement = Arrangement.spacedBy(14.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      GlassIconTile(
                        icon = if (isPrivate) Icons.Outlined.Shield else Icons.Outlined.Lock,
                        tint = MaterialTheme.colorScheme.primary,
                        size = 48.dp,
                        iconSize = 24.dp,
                      )
                      Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                      ) {
                        Text(
                          text = label,
                          style = MaterialTheme.typography.titleMedium,
                          color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                          text = desc,
                          style = MaterialTheme.typography.bodySmall,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                      }
                      Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = stringResource(R.string.chooser_open_vault, label),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                  }
                }
                is VaultSlotInfo.Damaged -> {
                  GlassCard(
                    modifier = Modifier.testTag("chooser_damaged_vault_${info.slot.dirName}"),
                    contentPadding = PaddingValues(18.dp),
                  ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                      Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                      ) {
                        Icon(
                          imageVector = Icons.Outlined.ErrorOutline,
                          contentDescription = null,
                          tint = MaterialTheme.colorScheme.error,
                        )
                        Text(
                          text = stringResource(R.string.chooser_damaged_title),
                          style = MaterialTheme.typography.titleMedium,
                          color = MaterialTheme.colorScheme.error,
                        )
                      }
                      Text(
                        text = stringResource(R.string.chooser_damaged_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                    }
                  }
                }
                else -> Unit
              }
            }
          }

          if (snapshot.canAddAnotherVault) {
            GlassButton(
              text = stringResource(R.string.action_add_another_vault),
              onClick = onAddAnotherVault,
              isPrimary = true,
              leadingIcon = Icons.Outlined.Add,
              minHeight = 52.dp,
              modifier = Modifier.fillMaxWidth(),
              testTag = "chooser_add_another_vault_button",
            )

            GlassButton(
              text = stringResource(R.string.welcome_restore_backup),
              onClick = onRestoreBackup,
              isPrimary = false,
              minHeight = 52.dp,
              modifier = Modifier.fillMaxWidth(),
              testTag = "chooser_restore_backup_button",
            )
          }

          GlassCard(
            fillColor = AegisGlassFillLow,
            contentPadding = PaddingValues(14.dp),
          ) {
            Row(
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.Top,
            ) {
              Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(18.dp),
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
  }

  if (showRemoveUnfinishedDialog) {
    RemoveUnfinishedSetupDialog(
      onDismiss = onDismissRemoveUnfinishedSetup,
      onConfirm = onConfirmRemoveUnfinishedSetup,
      confirmTestTag = "chooser_confirm_remove_unfinished_button",
    )
  }
}
