package com.aegisvault.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.aegisvault.app.IncomingShare
import com.aegisvault.app.R
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.viewmodel.ItemFilter
import com.aegisvault.app.ui.viewmodel.OrganizerDialog
import com.aegisvault.app.ui.viewmodel.OrganizerMessage
import com.aegisvault.app.ui.viewmodel.OrganizerUiState
import com.aegisvault.app.vault.DashboardVaultItem

/** What the item lists can do beyond opening, renaming, and sharing. Null in simple previews. */
interface OrganizerActions {
  fun setHomeFilter(filter: ItemFilter)
  fun setCategoryFilter(filter: ItemFilter)
  fun toggleSelected(id: String)
  fun select(ids: Set<String>)
  fun clearSelection()
  fun setFavourite(ids: Set<String>, favourite: Boolean)
  fun setPinned(ids: Set<String>, pinned: Boolean)
  fun openDialog(dialog: OrganizerDialog)
  fun openTrash()
  fun openCamera()
  fun dismissMessage()
  fun markNoticesSeen()
  fun dismissNotice(index: Int)
  suspend fun loadThumbnail(item: DashboardVaultItem)
}

@Composable
fun FolderFilterRow(
  folders: List<String>,
  filter: ItemFilter,
  onSelect: (ItemFilter) -> Unit,
  onOpenDialog: (OrganizerDialog) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState())
      .testTag("folder_filter_row"),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    GlassChip(
      selected = filter == ItemFilter.All,
      label = stringResource(R.string.filter_all),
      onClick = { onSelect(ItemFilter.All) },
    )
    GlassChip(
      selected = filter == ItemFilter.Favourites,
      label = stringResource(R.string.filter_favourites),
      onClick = { onSelect(ItemFilter.Favourites) },
      leadingIcon = Icons.Outlined.StarBorder,
      modifier = Modifier.testTag("filter_favourites"),
    )
    folders.forEach { name ->
      val selected = filter == ItemFilter.Folder(name)
      GlassChip(
        selected = selected,
        label = name,
        onClick = { onSelect(ItemFilter.Folder(name)) },
        leadingIcon = Icons.Outlined.FolderOpen,
        modifier = Modifier.testTag("filter_folder_$name"),
      )
      if (selected) {
        IconButton(onClick = { onOpenDialog(OrganizerDialog.RenameFolder(name)) }) {
          Icon(Icons.Outlined.DriveFileRenameOutline, stringResource(R.string.folder_rename_title))
        }
        IconButton(onClick = { onOpenDialog(OrganizerDialog.DeleteFolder(name)) }) {
          Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.folder_delete_title))
        }
      }
    }
    GlassChip(
      selected = false,
      label = stringResource(R.string.folder_new),
      onClick = { onOpenDialog(OrganizerDialog.NewFolder()) },
      leadingIcon = Icons.Outlined.CreateNewFolder,
      modifier = Modifier.testTag("folder_new_chip"),
    )
  }
}

@Composable
fun OrganizerMessageBanner(message: OrganizerMessage, onDismiss: () -> Unit) {
  val text = stringResource(message.textRes, *message.args.toTypedArray())
  NoticeBanner(text, message.isError, onDismiss, Modifier.testTag("organizer_message"))
}

@Composable
fun NoticeBanner(text: String, isError: Boolean, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
  val container = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
  val content = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = AegisCardShape,
    color = container,
    border = BorderStroke(1.dp, content.copy(alpha = 0.3f)),
  ) {
    Row(
      modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = content,
        modifier = Modifier.weight(1f),
      )
      IconButton(onClick = onDismiss) {
        Icon(Icons.Outlined.Close, stringResource(R.string.dashboard_action_dismiss), tint = content)
      }
    }
  }
}

/** Text and buttons shared by every organizer dialog. */
@Composable
fun AegisSimpleDialog(
  title: String,
  body: String?,
  confirmLabel: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  destructive: Boolean = false,
  busy: Boolean = false,
  confirmEnabled: Boolean = true,
  dismissLabel: String = stringResource(R.string.action_cancel),
  content: @Composable () -> Unit = {},
) {
  AlertDialog(
    onDismissRequest = { if (!busy) onDismiss() },
    modifier = GlassDialogSurfaceModifier().testTag("organizer_dialog"),
    containerColor = AegisDialogSurface,
    shape = AegisCardShape,
    title = { Text(text = title, style = MaterialTheme.typography.titleLarge) },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (body != null) {
          Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        content()
      }
    },
    confirmButton = {
      TextButton(
        onClick = onConfirm,
        enabled = !busy && confirmEnabled,
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("organizer_dialog_confirm"),
      ) {
        Text(
          text = confirmLabel,
          color = if (destructive && !busy && confirmEnabled) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified,
        )
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(text = dismissLabel)
      }
    },
  )
}

@Composable
fun PassphraseField(
  value: String,
  label: String,
  errorRes: Int?,
  visible: Boolean,
  enabled: Boolean,
  onValueChange: (String) -> Unit,
  onToggleVisible: () -> Unit,
  keyboardType: KeyboardType = KeyboardType.Password,
) {
  GlassTextField(
    value = value,
    onValueChange = onValueChange,
    enabled = enabled,
    isError = errorRes != null,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("organizer_passphrase_input"),
    label = { Text(label) },
    supportingText = errorRes?.let { { Text(stringResource(it)) } },
    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = keyboardType, autoCorrectEnabled = false),
    trailingIcon = {
      IconButton(onClick = onToggleVisible) {
        Icon(
          imageVector = if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
          contentDescription = stringResource(R.string.passphrase_toggle_visibility),
        )
      }
    },
  )
}

data class OrganizerDialogCallbacks(
  val onDismiss: () -> Unit,
  val onInput: (String) -> Unit,
  val onToggleVisible: () -> Unit,
  val onOpenDialog: (OrganizerDialog) -> Unit,
  val onCreateFolder: (Set<String>) -> Unit,
  val onRenameFolder: (String) -> Unit,
  val onDeleteFolder: (String) -> Unit,
  val onMoveToFolder: (Set<String>, String) -> Unit,
  val onTrash: (Set<String>) -> Unit,
  val onDeleteForever: (Set<String>) -> Unit,
  val onEmptyTrash: () -> Unit,
  val onMoveToVault: (Set<String>) -> Unit,
  val onExport: (Set<String>) -> Unit,
)

@Composable
fun OrganizerDialogsHost(
  state: OrganizerUiState,
  vaultLabel: String,
  otherVaultLabel: String?,
  callbacks: OrganizerDialogCallbacks,
) {
  val dialog = state.dialog ?: return
  val busy = state.isBusy

  @Composable
  fun nameField() {
    GlassTextField(
      value = state.input,
      onValueChange = callbacks.onInput,
      enabled = !busy,
      isError = state.inputErrorRes != null,
      label = { Text(stringResource(R.string.folder_name_label)) },
      supportingText = state.inputErrorRes?.let { { Text(stringResource(it)) } },
      modifier = Modifier
        .fillMaxWidth()
        .testTag("folder_name_input"),
    )
  }

  @Composable
  fun progress() {
    if (busy && state.progressTotal > 0) {
      Text(
        text = stringResource(R.string.organizer_progress, state.progressDone, state.progressTotal),
        style = MaterialTheme.typography.bodySmall,
      )
      LinearProgressIndicator(
        progress = { state.progressDone.toFloat() / state.progressTotal },
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }

  when (dialog) {
    is OrganizerDialog.Details -> ItemDetailsDialog(dialog.item, callbacks.onDismiss)

    is OrganizerDialog.NewFolder -> AegisSimpleDialog(
      title = stringResource(R.string.folder_new),
      body = null,
      confirmLabel = stringResource(R.string.folder_create),
      confirmEnabled = state.input.isNotBlank(),
      busy = busy,
      onConfirm = { callbacks.onCreateFolder(dialog.ids) },
      onDismiss = callbacks.onDismiss,
    ) { nameField() }

    is OrganizerDialog.RenameFolder -> AegisSimpleDialog(
      title = stringResource(R.string.folder_rename_title),
      body = null,
      confirmLabel = stringResource(R.string.folder_rename_confirm),
      confirmEnabled = state.input.isNotBlank(),
      busy = busy,
      onConfirm = { callbacks.onRenameFolder(dialog.name) },
      onDismiss = callbacks.onDismiss,
    ) { nameField() }

    is OrganizerDialog.DeleteFolder -> AegisSimpleDialog(
      title = stringResource(R.string.folder_delete_title),
      body = stringResource(R.string.folder_delete_body, dialog.name),
      confirmLabel = stringResource(R.string.folder_delete_title),
      destructive = true,
      busy = busy,
      onConfirm = { callbacks.onDeleteFolder(dialog.name) },
      onDismiss = callbacks.onDismiss,
    )

    is OrganizerDialog.ChooseFolder -> AegisSimpleDialog(
      title = stringResource(R.string.action_move_to_folder),
      body = null,
      confirmLabel = stringResource(R.string.folder_new),
      busy = busy,
      onConfirm = { callbacks.onOpenDialog(OrganizerDialog.NewFolder(dialog.ids)) },
      onDismiss = callbacks.onDismiss,
    ) {
      Column {
        TextButton(onClick = { callbacks.onMoveToFolder(dialog.ids, "") }, enabled = !busy) {
          Text(stringResource(R.string.folder_none))
        }
        state.folders.forEach { name ->
          TextButton(
            onClick = { callbacks.onMoveToFolder(dialog.ids, name) },
            enabled = !busy,
            modifier = Modifier.testTag("choose_folder_$name"),
          ) {
            Text(name)
          }
        }
      }
    }

    is OrganizerDialog.TrashItems -> AegisSimpleDialog(
      title = pluralStringResource(R.plurals.trash_items_title, dialog.ids.size, dialog.ids.size),
      body = stringResource(R.string.trash_items_body),
      confirmLabel = stringResource(R.string.action_move_to_trash),
      destructive = true,
      busy = busy,
      onConfirm = { callbacks.onTrash(dialog.ids) },
      onDismiss = callbacks.onDismiss,
    )

    is OrganizerDialog.DeleteForever -> AegisSimpleDialog(
      title = stringResource(R.string.trash_delete_forever),
      body = stringResource(R.string.trash_delete_forever_body),
      confirmLabel = stringResource(R.string.trash_delete_forever),
      destructive = true,
      busy = busy,
      onConfirm = { callbacks.onDeleteForever(dialog.ids) },
      onDismiss = callbacks.onDismiss,
    )

    OrganizerDialog.EmptyTrash -> AegisSimpleDialog(
      title = stringResource(R.string.trash_empty_action),
      body = stringResource(R.string.trash_delete_forever_body),
      confirmLabel = stringResource(R.string.trash_empty_action),
      destructive = true,
      busy = busy,
      onConfirm = callbacks.onEmptyTrash,
      onDismiss = callbacks.onDismiss,
    )

    is OrganizerDialog.MoveToVault -> AegisSimpleDialog(
      title = stringResource(R.string.move_vault_title, otherVaultLabel.orEmpty()),
      body = pluralStringResource(
        R.plurals.move_vault_body,
        dialog.ids.size,
        dialog.ids.size,
        vaultLabel,
        otherVaultLabel.orEmpty(),
      ),
      confirmLabel = stringResource(R.string.move_vault_confirm),
      confirmEnabled = state.input.isNotEmpty() && otherVaultLabel != null,
      busy = busy,
      onConfirm = { callbacks.onMoveToVault(dialog.ids) },
      onDismiss = callbacks.onDismiss,
    ) {
      PassphraseField(
        value = state.input,
        label = stringResource(R.string.move_vault_passphrase_label, otherVaultLabel.orEmpty()),
        errorRes = state.inputErrorRes,
        visible = state.showPassphrase,
        enabled = !busy,
        onValueChange = callbacks.onInput,
        onToggleVisible = callbacks.onToggleVisible,
      )
      progress()
    }

    is OrganizerDialog.ExportItems -> AegisSimpleDialog(
      title = pluralStringResource(R.plurals.export_many_title, dialog.ids.size, dialog.ids.size),
      body = stringResource(R.string.export_many_body),
      confirmLabel = stringResource(R.string.export_many_confirm),
      confirmEnabled = state.input.isNotEmpty(),
      busy = busy,
      onConfirm = { callbacks.onExport(dialog.ids) },
      onDismiss = callbacks.onDismiss,
    ) {
      if (!busy || state.progressTotal == 0) {
        PassphraseField(
          value = state.input,
          label = stringResource(R.string.move_vault_passphrase_label, vaultLabel),
          errorRes = state.inputErrorRes,
          visible = state.showPassphrase,
          enabled = !busy,
          onValueChange = callbacks.onInput,
          onToggleVisible = callbacks.onToggleVisible,
        )
      }
      progress()
    }
  }
}

@Composable
fun IncomingShareDialog(
  share: IncomingShare,
  vaultLabel: String,
  onSave: () -> Unit,
  onDismiss: () -> Unit,
) {
  AegisSimpleDialog(
    title = stringResource(R.string.incoming_title, vaultLabel),
    body = if (share.text != null) {
      stringResource(R.string.incoming_text_body)
    } else {
      pluralStringResource(R.plurals.incoming_files_body, share.uris.size, share.uris.size)
    },
    confirmLabel = stringResource(R.string.incoming_save),
    dismissLabel = stringResource(R.string.incoming_discard),
    onConfirm = onSave,
    onDismiss = onDismiss,
  )
}
