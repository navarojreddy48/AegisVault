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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.ExportDialogsHost
import com.aegisvault.app.ui.viewmodel.NoteEditorUiState

@Composable
fun NoteEditorScreen(
  uiState: NoteEditorUiState,
  onTitleChange: (String) -> Unit,
  onBodyChange: (String) -> Unit,
  onSaveClick: () -> Unit,
  onBackClick: () -> Unit,
  onSaveAndLeave: () -> Unit,
  onDiscardAndLeave: () -> Unit,
  onDismissUnsavedDialog: () -> Unit,
  onLockVault: () -> Unit,
  onRequestExport: () -> Unit,
  onContinueExportWarning: () -> Unit,
  onExportPassphraseChange: (String) -> Unit,
  onToggleExportPassphraseVisibility: () -> Unit,
  onSubmitExportReauth: () -> Unit,
  onDismissExportDialog: () -> Unit,
) {
  var menuExpanded by remember { mutableStateOf(false) }

  BackHandler(enabled = true, onBack = onBackClick)

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      AegisTopAppBar(
        title = stringResource(R.string.note_editor_title),
        onNavigateBack = onBackClick,
        onLockClick = onLockVault,
        extraActions = {
          if (!uiState.loadError && !uiState.isLoading) {
            Button(
              onClick = onSaveClick,
              enabled = !uiState.isSaving && uiState.hasContent && (uiState.isDirty || uiState.savedMetadata == null),
              modifier = Modifier
                .padding(end = 4.dp)
                .heightIn(min = 48.dp)
                .testTag("note_editor_save_button"),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              shape = MaterialTheme.shapes.small,
              colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
              ),
            ) {
              if (uiState.isSaving) {
                CircularProgressIndicator(
                  modifier = Modifier.size(16.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.onSecondary,
                )
              } else {
                Icon(
                  imageVector = Icons.Outlined.Save,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
                Text(
                  text = stringResource(R.string.note_editor_save),
                  modifier = Modifier.padding(start = 6.dp),
                  style = MaterialTheme.typography.labelLarge,
                )
              }
            }
          }
          if (uiState.savedMetadata != null) {
            Box {
              IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.testTag("note_editor_more_menu"),
              ) {
                Icon(
                  imageVector = Icons.Outlined.MoreVert,
                  contentDescription = stringResource(R.string.item_viewer_more_actions),
                )
              }
              DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
              ) {
                DropdownMenuItem(
                  text = { Text(stringResource(R.string.export_action)) },
                  leadingIcon = { Icon(Icons.Outlined.FileDownload, contentDescription = null) },
                  onClick = {
                    menuExpanded = false
                    onRequestExport()
                  },
                )
              }
            }
          }
        },
      )
    },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .imePadding(),
      contentAlignment = Alignment.TopCenter,
    ) {
      when {
        uiState.isLoading -> {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
              modifier = Modifier.size(28.dp),
              strokeWidth = 2.5.dp,
              color = MaterialTheme.colorScheme.secondary,
            )
          }
        }

        uiState.loadError -> {
          Surface(
            modifier = Modifier
              .padding(24.dp)
              .widthIn(max = 460.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
          ) {
            Column(
              modifier = Modifier.padding(24.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(36.dp),
              )
              Text(
                text = stringResource(R.string.note_editor_load_error),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
              )
              OutlinedButton(
                onClick = onBackClick,
                modifier = Modifier.heightIn(min = 48.dp),
              ) {
                Text(text = stringResource(R.string.note_editor_return))
              }
            }
          }
        }

        else -> {
          Column(
            modifier = Modifier
              .widthIn(max = 760.dp)
              .fillMaxSize()
              .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            val statusRes = uiState.export.statusMessageRes ?: uiState.statusMessageRes
            val isError = if (uiState.export.statusMessageRes != null) {
              uiState.export.statusIsError
            } else {
              uiState.statusIsError
            }

            if (statusRes != null) {
              Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = if (isError) {
                  MaterialTheme.colorScheme.errorContainer
                } else {
                  MaterialTheme.colorScheme.secondaryContainer
                },
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Icon(
                    imageVector = if (isError) Icons.Outlined.ErrorOutline else Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = if (isError) {
                      MaterialTheme.colorScheme.onErrorContainer
                    } else {
                      MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.size(16.dp),
                  )
                  Text(
                    text = stringResource(statusRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isError) {
                      MaterialTheme.colorScheme.onErrorContainer
                    } else {
                      MaterialTheme.colorScheme.onSecondaryContainer
                    },
                  )
                }
              }
            } else if (uiState.isDirty && uiState.hasContent) {
              Text(
                text = stringResource(R.string.note_editor_unsaved_indicator),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
              )
            }

            OutlinedTextField(
              value = uiState.title,
              onValueChange = onTitleChange,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("note_editor_title_input"),
              enabled = !uiState.isSaving,
              singleLine = true,
              label = { Text(stringResource(R.string.note_editor_title_label)) },
              shape = MaterialTheme.shapes.medium,
              colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                focusedBorderColor = MaterialTheme.colorScheme.secondary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
              ),
            )

            OutlinedTextField(
              value = uiState.body,
              onValueChange = onBodyChange,
              modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("note_editor_body_input"),
              enabled = !uiState.isSaving,
              label = { Text(stringResource(R.string.note_editor_body_label)) },
              placeholder = { Text(stringResource(R.string.note_editor_body_placeholder)) },
              shape = MaterialTheme.shapes.medium,
              colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surface,
                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                focusedBorderColor = MaterialTheme.colorScheme.secondary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
              ),
            )
          }
        }
      }
    }
  }

  if (uiState.showUnsavedDialog) {
    AlertDialog(
      onDismissRequest = onDismissUnsavedDialog,
      containerColor = MaterialTheme.colorScheme.surface,
      title = {
        Text(
          text = stringResource(R.string.note_editor_unsaved_title),
          style = MaterialTheme.typography.titleLarge,
        )
      },
      text = {
        Text(
          text = stringResource(R.string.note_editor_unsaved_body),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      },
      confirmButton = {
        Button(
          onClick = onSaveAndLeave,
          modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("note_unsaved_save_button"),
        ) {
          Text(text = stringResource(R.string.note_editor_unsaved_save_leave))
        }
      },
      dismissButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          TextButton(
            onClick = onDiscardAndLeave,
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("note_unsaved_discard_button"),
          ) {
            Text(
              text = stringResource(R.string.note_editor_unsaved_discard),
              color = MaterialTheme.colorScheme.error,
            )
          }
          TextButton(
            onClick = onDismissUnsavedDialog,
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(text = stringResource(R.string.note_editor_unsaved_stay))
          }
        }
      },
    )
  }

  ExportDialogsHost(
    exportState = uiState.export,
    onContinueFromWarning = onContinueExportWarning,
    onPassphraseChange = onExportPassphraseChange,
    onTogglePassphraseVisibility = onToggleExportPassphraseVisibility,
    onSubmitReauth = onSubmitExportReauth,
    onDismiss = onDismissExportDialog,
  )
}
