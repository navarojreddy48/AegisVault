package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Print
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.ExportDialogsHost
import com.aegisvault.app.ui.components.GlassDialogSurfaceModifier
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisFieldShape
import com.aegisvault.app.ui.theme.AegisOpaqueSurface
import com.aegisvault.app.ui.viewmodel.NoteEditorUiState
import com.aegisvault.app.ui.viewmodel.NoteSaveStatus

@Composable
fun NoteEditorScreen(
  uiState: NoteEditorUiState,
  onTitleChange: (String) -> Unit,
  onBodyChange: (String) -> Unit,
  onSaveClick: () -> Unit,
  onRetryAutosave: () -> Unit,
  onBackClick: () -> Unit,
  onSaveAndLeave: () -> Unit,
  onDiscardAndLeave: () -> Unit,
  onDismissUnsavedDialog: () -> Unit,
  onRequestRestoreOpenedVersion: () -> Unit,
  onConfirmRestoreOpenedVersion: () -> Unit,
  onDismissRestoreVersionDialog: () -> Unit,
  onKeepPreviousVersionAndLeave: () -> Unit,
  onSaveEmptyNoteAndLeave: () -> Unit,
  onKeepPreviousVersionAndStay: () -> Unit = onKeepPreviousVersionAndLeave,
  onSaveEmptyNoteAndStay: () -> Unit = onSaveEmptyNoteAndLeave,
  onDeleteNoteAndLeave: () -> Unit,
  onDismissEmptyExistingNoteDialog: () -> Unit,
  onRetrySaveAndLeave: () -> Unit,
  onDismissLeaveFailedDialog: () -> Unit,
  onLockVault: () -> Unit,
  onRequestExport: () -> Unit,
  onRequestShare: () -> Unit = {},
  onRequestPrint: () -> Unit = {},
  onRequestPasswordPdf: () -> Unit = {},
  onContinueExportWarning: () -> Unit,
  onExportPassphraseChange: (String) -> Unit,
  onToggleExportPassphraseVisibility: () -> Unit,
  onSubmitExportReauth: () -> Unit,
  onDismissExportDialog: () -> Unit,
  vaultLabel: String? = null,
) {
  var menuExpanded by remember { mutableStateOf(false) }
  val topTitle = stringResource(R.string.note_editor_short_title)
  val saveEnabled = !uiState.isLoading && !uiState.loadError && (uiState.hasContent || uiState.isExistingNote)

  BackHandler(enabled = true, onBack = onBackClick)

  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = topTitle,
          onNavigateBack = onBackClick,
          onLockClick = onLockVault,
          compactLockIcon = true,
          extraActions = {
            if (uiState.savedMetadata != null || uiState.hasContent || uiState.canRestoreOpenedVersion) {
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
                  containerColor = AegisDialogSurface,
                  modifier = GlassDialogSurfaceModifier(MaterialTheme.shapes.medium),
                ) {
                  if (uiState.canRestoreOpenedVersion) {
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.note_menu_restore_opened)) },
                      leadingIcon = { Icon(Icons.Outlined.History, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        onRequestRestoreOpenedVersion()
                      },
                      modifier = Modifier.testTag("note_menu_restore_opened"),
                    )
                  }
                  if (uiState.savedMetadata != null || uiState.hasContent) {
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.share_action)) },
                      leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        onRequestShare()
                      },
                      modifier = Modifier.testTag("note_menu_share"),
                    )
                  }
                  if (uiState.savedMetadata != null || uiState.hasContent) {
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.pdf_password_action)) },
                      leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        onRequestPasswordPdf()
                      },
                      modifier = Modifier.testTag("note_menu_password_pdf"),
                    )
                    DropdownMenuItem(
                      text = { Text(stringResource(R.string.print_action)) },
                      leadingIcon = { Icon(Icons.Outlined.Print, contentDescription = null) },
                      onClick = {
                        menuExpanded = false
                        onRequestPrint()
                      },
                      modifier = Modifier.testTag("note_menu_print"),
                    )
                  }
                  if (uiState.savedMetadata != null) {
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
            }
          },
          trailingAction = {
            IconButton(
              onClick = onSaveClick,
              enabled = saveEnabled,
              modifier = Modifier.testTag("note_editor_save_button"),
            ) {
              if (uiState.isSaving) {
                CircularProgressIndicator(
                  modifier = Modifier.size(20.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.secondary,
                )
              } else {
                Icon(
                  imageVector = Icons.Outlined.Check,
                  contentDescription = stringResource(R.string.note_editor_save_cd),
                  tint = if (saveEnabled) {
                    MaterialTheme.colorScheme.secondary
                  } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                  },
                )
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
          .consumeWindowInsets(innerPadding),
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
              shape = AegisCardShape,
              color = AegisDialogSurface,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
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
            val scrollState = rememberScrollState()
            val density = LocalDensity.current
            var topSectionHeightPx by remember { mutableIntStateOf(0) }
            val verticalPadding = 16.dp
            val sectionSpacing = 12.dp
            val textFieldColors = OutlinedTextFieldDefaults.colors(
              focusedTextColor = MaterialTheme.colorScheme.onBackground,
              unfocusedTextColor = MaterialTheme.colorScheme.onBackground,
              cursorColor = MaterialTheme.colorScheme.primary,
              focusedLabelColor = MaterialTheme.colorScheme.primary,
              unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
              focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
              unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
              focusedContainerColor = AegisOpaqueSurface,
              unfocusedContainerColor = AegisOpaqueSurface,
              focusedBorderColor = MaterialTheme.colorScheme.primary,
              unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            )

            BoxWithConstraints(
              modifier = Modifier.fillMaxSize(),
              contentAlignment = Alignment.TopCenter,
            ) {
              val topSectionHeightDp = with(density) { topSectionHeightPx.toDp() }
              val bodyMinHeight = (maxHeight - verticalPadding * 2 - topSectionHeightDp - sectionSpacing)
                .coerceAtLeast(160.dp)

              Column(
                modifier = Modifier
                  .widthIn(max = 760.dp)
                  .fillMaxWidth()
                  .verticalScroll(scrollState)
                  .padding(horizontal = 20.dp, vertical = verticalPadding),
                verticalArrangement = Arrangement.spacedBy(sectionSpacing),
              ) {
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { topSectionHeightPx = it.height },
                  verticalArrangement = Arrangement.spacedBy(sectionSpacing),
                ) {
                  // Compact save status indicator (always tappable to retry on failure).
                  if (uiState.export.statusMessageRes != null) {
                    val isError = uiState.export.statusIsError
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
                          text = stringResource(uiState.export.statusMessageRes),
                          style = MaterialTheme.typography.bodySmall,
                          color = if (isError) {
                            MaterialTheme.colorScheme.onErrorContainer
                          } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                          },
                        )
                      }
                    }
                  } else {
                    val statusLabelRes = when (uiState.saveStatus) {
                      NoteSaveStatus.SAVING -> R.string.note_status_saving
                      NoteSaveStatus.SAVED -> R.string.note_status_saved
                      NoteSaveStatus.FAILED -> R.string.note_status_not_saved_retry
                      NoteSaveStatus.IDLE -> if (!uiState.autosaveEnabled && uiState.isDirty && uiState.hasContent) {
                        R.string.note_editor_unsaved_indicator
                      } else {
                        null
                      }
                    }
                    if (statusLabelRes != null) {
                      val isFailed = uiState.saveStatus == NoteSaveStatus.FAILED
                      Text(
                        text = stringResource(statusLabelRes),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier
                          .then(
                            if (isFailed) {
                              Modifier
                                .heightIn(min = 48.dp)
                                .clickable(onClick = onRetryAutosave)
                                .padding(vertical = 12.dp)
                            } else {
                              Modifier
                            },
                          )
                          .testTag("note_editor_save_status"),
                      )
                    }
                  }

                  // NEVER disable text fields during autosave so typing, cursor, and keyboard are undisturbed.
                  OutlinedTextField(
                    value = uiState.title,
                    onValueChange = onTitleChange,
                    modifier = Modifier
                      .fillMaxWidth()
                      .testTag("note_editor_title_input"),
                    enabled = true,
                    singleLine = true,
                    label = { Text(stringResource(R.string.note_editor_title_label)) },
                    shape = AegisFieldShape,
                    colors = textFieldColors,
                  )
                }

                OutlinedTextField(
                  value = uiState.body,
                  onValueChange = onBodyChange,
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(bodyMinHeight)
                    .testTag("note_editor_body_input"),
                  enabled = true,
                  label = { Text(stringResource(R.string.note_editor_body_label)) },
                  placeholder = { Text(stringResource(R.string.note_editor_body_placeholder)) },
                  shape = AegisFieldShape,
                  colors = textFieldColors,
                )
              }
            }
          }
        }
      }
    }
  }

  if (uiState.showUnsavedDialog) {
    AlertDialog(
      onDismissRequest = onDismissUnsavedDialog,
      modifier = GlassDialogSurfaceModifier(),
      containerColor = AegisDialogSurface,
      shape = AegisCardShape,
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

  if (uiState.showRestoreVersionDialog) {
    AlertDialog(
      onDismissRequest = onDismissRestoreVersionDialog,
      modifier = GlassDialogSurfaceModifier(),
      containerColor = AegisDialogSurface,
      shape = AegisCardShape,
      title = { Text(stringResource(R.string.note_restore_opened_title)) },
      text = {
        Text(
          text = stringResource(R.string.note_restore_opened_body),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      },
      confirmButton = {
        Button(
          onClick = onConfirmRestoreOpenedVersion,
          modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("note_restore_opened_confirm"),
        ) {
          Text(stringResource(R.string.note_restore_opened_confirm))
        }
      },
      dismissButton = {
        TextButton(
          onClick = onDismissRestoreVersionDialog,
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.note_restore_opened_cancel))
        }
      },
    )
  }

  if (uiState.showEmptyExistingNoteDialog) {
    val fromSave = uiState.emptyExistingNoteFromSave
    AlertDialog(
      onDismissRequest = onDismissEmptyExistingNoteDialog,
      modifier = GlassDialogSurfaceModifier(),
      containerColor = AegisDialogSurface,
      shape = AegisCardShape,
      title = { Text(stringResource(R.string.note_empty_existing_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = stringResource(
              if (fromSave) R.string.note_empty_existing_save_body else R.string.note_empty_existing_body,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          OutlinedButton(
            onClick = if (fromSave) onSaveEmptyNoteAndStay else onSaveEmptyNoteAndLeave,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .testTag("note_empty_save_empty"),
          ) {
            Text(stringResource(R.string.note_empty_save_empty))
          }
          OutlinedButton(
            onClick = onDeleteNoteAndLeave,
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .testTag("note_empty_delete"),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
          ) {
            Text(stringResource(R.string.note_empty_delete))
          }
        }
      },
      confirmButton = {
        Button(
          onClick = if (fromSave) onKeepPreviousVersionAndStay else onKeepPreviousVersionAndLeave,
          modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("note_empty_keep_previous"),
        ) {
          Text(stringResource(R.string.note_empty_keep_previous))
        }
      },
      dismissButton = {
        TextButton(
          onClick = onDismissEmptyExistingNoteDialog,
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.note_editor_unsaved_stay))
        }
      },
    )
  }

  if (uiState.showLeaveFailedDialog) {
    AlertDialog(
      onDismissRequest = onDismissLeaveFailedDialog,
      modifier = GlassDialogSurfaceModifier(),
      containerColor = AegisDialogSurface,
      shape = AegisCardShape,
      title = { Text(stringResource(R.string.note_leave_failed_title)) },
      text = {
        Text(
          text = stringResource(R.string.note_leave_failed_body),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      },
      confirmButton = {
        Button(
          onClick = onRetrySaveAndLeave,
          modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("note_leave_failed_retry"),
        ) {
          Text(stringResource(R.string.note_leave_failed_retry))
        }
      },
      dismissButton = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          TextButton(
            onClick = onDiscardAndLeave,
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("note_leave_failed_leave"),
          ) {
            Text(
              text = stringResource(R.string.note_leave_failed_leave),
              color = MaterialTheme.colorScheme.error,
            )
          }
          TextButton(
            onClick = onDismissLeaveFailedDialog,
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            Text(stringResource(R.string.note_leave_failed_stay))
          }
        }
      },
    )
  }

  ExportDialogsHost(
    exportState = uiState.export,
    vaultLabel = vaultLabel,
    onContinueFromWarning = onContinueExportWarning,
    onPassphraseChange = onExportPassphraseChange,
    onTogglePassphraseVisibility = onToggleExportPassphraseVisibility,
    onSubmitReauth = onSubmitExportReauth,
    onDismiss = onDismissExportDialog,
  )
}
