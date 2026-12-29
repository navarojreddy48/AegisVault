package com.aegisvault.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.OrganizerMessageBanner
import com.aegisvault.app.ui.viewmodel.OrganizerDialog
import com.aegisvault.app.ui.viewmodel.OrganizerUiState
import com.aegisvault.app.vault.ByteSizeFormatter
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.isTrashExpired

@Composable
fun TrashScreen(
  state: OrganizerUiState,
  nowEpochMs: Long,
  onNavigateBack: () -> Unit,
  onLockVault: () -> Unit,
  onRestore: (String) -> Unit,
  onOpenDialog: (OrganizerDialog) -> Unit,
  onDismissMessage: () -> Unit,
) {
  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = stringResource(R.string.trash_title),
          onNavigateBack = onNavigateBack,
          onLockClick = onLockVault,
        )
      },
    ) { innerPadding ->
      Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
          modifier = Modifier.widthIn(max = 840.dp).fillMaxSize().testTag("trash_list"),
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          item(key = "note") {
            Column {
              Text(
                text = stringResource(if (state.trash.isEmpty()) R.string.trash_empty_body else R.string.trash_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              val expired = state.trash.filter { it.metadata.isTrashExpired(nowEpochMs) }.map { it.id }.toSet()
              if (expired.isNotEmpty()) {
                TextButton(
                  onClick = { onOpenDialog(OrganizerDialog.DeleteForever(expired)) },
                  enabled = !state.isBusy,
                  modifier = Modifier.testTag("trash_delete_expired_button"),
                ) {
                  Text(
                    stringResource(R.string.trash_delete_expired, expired.size),
                    color = MaterialTheme.colorScheme.error,
                  )
                }
              }
              if (state.trash.isNotEmpty()) {
                TextButton(
                  onClick = { onOpenDialog(OrganizerDialog.EmptyTrash) },
                  modifier = Modifier.testTag("trash_empty_button"),
                ) {
                  Text(stringResource(R.string.trash_empty_action), color = MaterialTheme.colorScheme.error)
                }
              }
            }
          }
          state.message?.let { message ->
            item(key = "message") { OrganizerMessageBanner(message, onDismissMessage) }
          }
          items(state.trash, key = { it.id }) { item ->
            val daysLeft = daysLeftInTrash(item.metadata.trashedAtEpochMs, nowEpochMs)
            GlassCard(contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
              Text(
                text = item.metadata.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              Text(
                text = ByteSizeFormatter.format(item.metadata.plaintextSizeBytes) + " · " +
                  if (daysLeft == 0) {
                    stringResource(R.string.trash_expired)
                  } else {
                    pluralStringResource(R.plurals.trash_days_left, daysLeft, daysLeft)
                  },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                  onClick = { onOpenDialog(OrganizerDialog.DeleteForever(setOf(item.id))) },
                  enabled = !state.isBusy,
                ) {
                  Text(stringResource(R.string.trash_delete_forever), color = MaterialTheme.colorScheme.error)
                }
                TextButton(
                  onClick = { onRestore(item.id) },
                  enabled = !state.isBusy,
                  modifier = Modifier.testTag("trash_restore_${item.id}"),
                ) {
                  Text(stringResource(R.string.trash_restore))
                }
              }
            }
          }
        }
      }
    }
  }
}

internal fun daysLeftInTrash(trashedAtEpochMs: Long, nowEpochMs: Long): Int {
  val day = 24L * 60L * 60L * 1000L
  val left = trashedAtEpochMs + VaultConstants.TRASH_RETENTION_MS - nowEpochMs
  return ((left + day - 1) / day).coerceIn(0L, 30L).toInt()
}
