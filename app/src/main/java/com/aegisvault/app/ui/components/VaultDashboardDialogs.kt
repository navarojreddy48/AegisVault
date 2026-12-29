package com.aegisvault.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisGlassBorderBottom
import com.aegisvault.app.ui.viewmodel.ImportBatchState
import com.aegisvault.app.ui.viewmodel.ImportFileProgress
import com.aegisvault.app.ui.viewmodel.ImportFileStatus
import com.aegisvault.app.vault.ByteSizeFormatter
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.VaultItemIntegrity

@Composable
fun ImportBatchDialog(
  batch: ImportBatchState,
  onCancel: () -> Unit,
  onDismiss: () -> Unit,
  onRemoveOriginals: () -> Unit = {},
) {
  var askingToRemove by remember { mutableStateOf(false) }
  val isRemoving = batch.removal?.isRunning == true
  if (askingToRemove && batch.removal == null) {
    RemoveOriginalsDialog(
      count = batch.removableCount,
      onConfirm = {
        askingToRemove = false
        onRemoveOriginals()
      },
      onKeep = { askingToRemove = false },
    )
    return
  }
  AlertDialog(
    onDismissRequest = {
      if (!batch.isRunning && !isRemoving) onDismiss()
    },
    modifier = GlassDialogSurfaceModifier(),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
    textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    title = {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = stringResource(
            if (batch.isRunning) R.string.import_progress_title else R.string.import_summary_title,
          ),
          style = MaterialTheme.typography.titleLarge,
        )
        Text(
          text = if (batch.isRunning) {
            stringResource(
              R.string.import_progress_counter,
              (batch.currentIndex + 1).coerceAtMost(batch.files.size.coerceAtLeast(1)),
              batch.files.size,
            )
          } else {
            stringResource(
              R.string.import_summary_counts,
              batch.importedCount,
              batch.skippedOrFailedCount,
            )
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (batch.isRunning) {
          Text(
            text = stringResource(R.string.import_progress_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.secondary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
          )
        }

        Surface(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 260.dp),
          shape = MaterialTheme.shapes.medium,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          border = aegisGlassBorderStroke(),
        ) {
          LazyColumn {
            items(batch.files, key = { it.index }) { entry ->
              ImportFileProgressRow(entry = entry, expectedCategory = batch.expectedCategory)
              if (entry.index < batch.files.lastIndex) {
                HorizontalDivider(
                  color = AegisGlassBorderBottom,
                )
              }
            }
          }
        }

        if (batch.isCompleted && batch.importedCount > 0) {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
          ) {
            Row(
              modifier = Modifier.padding(12.dp),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.Top,
            ) {
              Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier
                  .padding(top = 2.dp)
                  .size(18.dp),
              )
              Text(
                text = originalsMessage(batch),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.testTag("import_originals_message"),
              )
            }
          }
          if (batch.removableCount > 0 && batch.removal == null) {
            TextButton(
              onClick = { askingToRemove = true },
              modifier = Modifier.heightIn(min = 48.dp).testTag("import_remove_originals_button"),
            ) { Text(stringResource(R.string.originals_remove_action)) }
          }
        }
      }
    },
    confirmButton = {
      if (batch.isRunning) {
        TextButton(
          onClick = onCancel,
          modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("import_cancel_button"),
        ) {
          Text(
            text = stringResource(R.string.import_progress_cancel),
            color = MaterialTheme.colorScheme.error,
          )
        }
      } else {
        Button(
          onClick = onDismiss,
          enabled = !isRemoving,
          modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("import_summary_dismiss_button"),
          colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
          ),
        ) {
          Text(text = stringResource(R.string.dashboard_action_dismiss))
        }
      }
    },
  )
}

@Composable
private fun originalsMessage(batch: ImportBatchState): String {
  val removal = batch.removal ?: return stringResource(R.string.import_original_warning)
  return when {
    removal.isRunning -> stringResource(R.string.originals_removing)
    removal.keptCount == 0 -> stringResource(R.string.originals_removed_all, removal.removedCount)
    else -> stringResource(R.string.originals_removed_some, removal.removedCount, removal.keptCount)
  }
}

@Composable
private fun RemoveOriginalsDialog(count: Int, onConfirm: () -> Unit, onKeep: () -> Unit) {
  AlertDialog(
    onDismissRequest = onKeep,
    modifier = GlassDialogSurfaceModifier(),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    title = { Text(stringResource(R.string.originals_confirm_title, count)) },
    text = { Text(stringResource(R.string.originals_confirm_body)) },
    confirmButton = {
      TextButton(onClick = onConfirm, modifier = Modifier.testTag("originals_confirm_button")) {
        Text(stringResource(R.string.originals_confirm_action), color = MaterialTheme.colorScheme.error)
      }
    },
    dismissButton = {
      TextButton(onClick = onKeep, modifier = Modifier.testTag("originals_keep_button")) {
        Text(stringResource(R.string.originals_keep_action))
      }
    },
  )
}

@Composable
private fun ImportFileProgressRow(
  entry: ImportFileProgress,
  expectedCategory: VaultCategory? = null,
) {
  val statusText = when (entry.status) {
    ImportFileStatus.QUEUED -> stringResource(R.string.import_status_queued)
    ImportFileStatus.RUNNING -> stringResource(
      R.string.import_status_running,
      ByteSizeFormatter.format(entry.bytesRead),
    )
    ImportFileStatus.IMPORTED -> {
      val destCategory = entry.importedToCategory
      if (entry.importedToOtherCategory && destCategory != null) {
        stringResource(
          R.string.import_status_done_other_category,
          stringResource(destCategory.labelRes),
        )
      } else {
        stringResource(R.string.import_status_done)
      }
    }
    ImportFileStatus.UNSUPPORTED_TYPE -> stringResource(R.string.import_status_unsupported)
    ImportFileStatus.TOO_LARGE -> stringResource(
      if (expectedCategory == VaultCategory.VIDEOS) {
        R.string.import_status_video_too_large
      } else {
        R.string.import_status_too_large
      },
    )
    ImportFileStatus.LOW_STORAGE -> stringResource(R.string.import_status_low_storage)
    ImportFileStatus.CANCELLED -> stringResource(R.string.import_status_cancelled)
    ImportFileStatus.FAILED -> stringResource(R.string.import_status_failed)
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    when (entry.status) {
      ImportFileStatus.QUEUED -> Icon(
        imageVector = Icons.Outlined.HourglassEmpty,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
      ImportFileStatus.RUNNING -> CircularProgressIndicator(
        modifier = Modifier.size(18.dp),
        strokeWidth = 2.dp,
        color = MaterialTheme.colorScheme.secondary,
      )
      ImportFileStatus.IMPORTED -> Icon(
        imageVector = Icons.Outlined.CheckCircle,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.size(18.dp),
      )
      ImportFileStatus.UNSUPPORTED_TYPE,
      ImportFileStatus.TOO_LARGE,
      ImportFileStatus.LOW_STORAGE,
      ImportFileStatus.CANCELLED,
      ImportFileStatus.FAILED,
      -> Icon(
        imageVector = Icons.Outlined.ErrorOutline,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.error,
        modifier = Modifier.size(18.dp),
      )
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = entry.displayName,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = statusText,
        style = MaterialTheme.typography.bodySmall,
        color = when (entry.status) {
          ImportFileStatus.IMPORTED -> MaterialTheme.colorScheme.secondary
          ImportFileStatus.QUEUED, ImportFileStatus.RUNNING -> MaterialTheme.colorScheme.onSurfaceVariant
          else -> MaterialTheme.colorScheme.error
        },
      )
    }
  }
}

@Composable
fun RenameItemDialog(
  input: String,
  hasError: Boolean,
  isMutating: Boolean,
  onInputChange: (String) -> Unit,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = { if (!isMutating) onDismiss() },
    modifier = GlassDialogSurfaceModifier(),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    title = {
      Text(
        text = stringResource(R.string.dashboard_rename_title),
        style = MaterialTheme.typography.titleLarge,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassTextField(
          value = input,
          onValueChange = onInputChange,
          enabled = !isMutating,
          singleLine = true,
          isError = hasError,
          label = { Text(stringResource(R.string.dashboard_rename_label)) },
          modifier = Modifier
            .fillMaxWidth()
            .testTag("rename_item_input"),
        )
        if (hasError) {
          Text(
            text = stringResource(R.string.dashboard_rename_error),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        enabled = !isMutating,
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("rename_item_confirm_button"),
      ) {
        Text(text = stringResource(R.string.dashboard_action_save))
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        enabled = !isMutating,
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("rename_item_cancel_button"),
      ) {
        Text(text = stringResource(R.string.action_cancel))
      }
    },
  )
}

@Composable
fun DeleteItemDialog(
  item: DashboardVaultItem,
  isMutating: Boolean,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = { if (!isMutating) onDismiss() },
    modifier = GlassDialogSurfaceModifier(),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    icon = {
      Icon(
        imageVector = Icons.Outlined.WarningAmber,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.error,
      )
    },
    title = {
      Text(
        text = stringResource(if (item.isDamaged) R.string.dashboard_delete_title else R.string.trash_item_title),
        style = MaterialTheme.typography.titleLarge,
      )
    },
    text = {
      Text(
        text = stringResource(
          if (item.isDamaged) R.string.dashboard_delete_body else R.string.trash_item_body,
          item.metadata.name,
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        enabled = !isMutating,
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("delete_item_confirm_button"),
        colors = ButtonDefaults.buttonColors(
          containerColor = MaterialTheme.colorScheme.error,
          contentColor = MaterialTheme.colorScheme.onError,
        ),
      ) {
        Text(text = stringResource(if (item.isDamaged) R.string.dashboard_delete_confirm else R.string.action_move_to_trash))
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        enabled = !isMutating,
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("delete_item_cancel_button"),
      ) {
        Text(text = stringResource(R.string.action_cancel))
      }
    },
  )
}

@Composable
fun DamagedItemDialog(
  item: DashboardVaultItem,
  onDelete: () -> Unit,
  onDismiss: () -> Unit,
) {
  val bodyRes = if (item.integrity == VaultItemIntegrity.MISSING_FILE) {
    R.string.dashboard_item_damaged_missing_body
  } else {
    R.string.dashboard_item_damaged_length_body
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    modifier = GlassDialogSurfaceModifier(),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    icon = {
      Icon(
        imageVector = Icons.Outlined.WarningAmber,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.error,
      )
    },
    title = {
      Text(
        text = stringResource(R.string.dashboard_item_damaged_title),
        style = MaterialTheme.typography.titleLarge,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = item.metadata.name,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          text = stringResource(bodyRes),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    confirmButton = {
      TextButton(
        onClick = onDelete,
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(
          text = stringResource(R.string.dashboard_item_action_delete),
          color = MaterialTheme.colorScheme.error,
        )
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(text = stringResource(R.string.dashboard_action_dismiss))
      }
    },
  )
}
