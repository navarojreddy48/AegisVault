package com.aegisvault.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DamagedItemDialog
import com.aegisvault.app.ui.components.DeleteItemDialog
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.ImportBatchDialog
import com.aegisvault.app.ui.components.OfflineBadge
import com.aegisvault.app.ui.components.RenameItemDialog
import com.aegisvault.app.ui.components.SectionCard
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.viewmodel.DashboardContentState
import com.aegisvault.app.ui.viewmodel.VaultDashboardUiState
import com.aegisvault.app.ui.viewmodel.VaultSortOrder
import com.aegisvault.app.vault.ByteSizeFormatter
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.VaultItemType
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultDashboardScreen(
  uiState: VaultDashboardUiState,
  vaultLabel: String? = null,
  showSwitchVault: Boolean = false,
  showAddAnotherVault: Boolean = false,
  importLockedNotice: Boolean = false,
  onDismissImportLockedNotice: () -> Unit = {},
  recoveryWithoutPassphraseNotice: Boolean = false,
  onSearchQueryChange: (String) -> Unit,
  onClearSearch: () -> Unit,
  onSelectCategory: (VaultCategory) -> Unit,
  onSelectSortOrder: (VaultSortOrder) -> Unit,
  onSetAddSheetOpen: (Boolean) -> Unit,
  onImportFilesClick: () -> Unit,
  onCancelImport: () -> Unit,
  onDismissImportSummary: () -> Unit,
  onRetryLoad: () -> Unit,
  onDismissBannerError: () -> Unit,
  onRequestRename: (DashboardVaultItem) -> Unit,
  onRenameInputChange: (String) -> Unit,
  onConfirmRename: () -> Unit,
  onDismissRename: () -> Unit,
  onRequestDelete: (DashboardVaultItem) -> Unit,
  onConfirmDelete: () -> Unit,
  onDismissDelete: () -> Unit,
  onDamagedItemClick: (DashboardVaultItem) -> Unit,
  onDismissDamagedDialog: () -> Unit,
  onNewNoteClick: () -> Unit,
  onOpenItem: (DashboardVaultItem) -> Unit,
  onOpenBackupRecovery: () -> Unit,
  onOpenSecuritySettings: () -> Unit,
  onSwitchVaultClick: () -> Unit = {},
  onAddAnotherVaultClick: () -> Unit = {},
  onLockVault: () -> Unit,
) {
  val filteredItems = remember(
    uiState.contentState,
    uiState.searchQuery,
    uiState.selectedCategory,
    uiState.sortOrder,
  ) {
    uiState.filteredItems()
  }

  val resolvedTitle = vaultLabel?.let { stringResource(R.string.dashboard_title_vault, it) }
    ?: stringResource(R.string.dashboard_title)

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      AegisTopAppBar(
        title = resolvedTitle,
        onSettingsClick = onOpenSecuritySettings,
        onLockClick = onLockVault,
      )
    },
    floatingActionButton = {
      val addContentDesc = stringResource(R.string.action_add_content_desc)
      ExtendedFloatingActionButton(
        onClick = { onSetAddSheetOpen(true) },
        modifier = Modifier
          .testTag("dashboard_add_fab")
          .semantics { contentDescription = addContentDesc },
        shape = MaterialTheme.shapes.medium,
        containerColor = MaterialTheme.colorScheme.secondary,
        contentColor = MaterialTheme.colorScheme.onSecondary,
        icon = {
          Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = null,
          )
        },
        text = {
          Text(
            text = stringResource(R.string.action_add),
            style = MaterialTheme.typography.labelLarge,
          )
        },
      )
    },
  ) { innerPadding ->
    BoxWithConstraints(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
      contentAlignment = Alignment.TopCenter,
    ) {
      val isWide = maxWidth >= 680.dp
      val horizontalPadding = if (isWide) 32.dp else 20.dp

      LazyColumn(
        modifier = Modifier
          .widthIn(max = 840.dp)
          .fillMaxSize()
          .testTag("dashboard_items_list"),
        contentPadding = PaddingValues(
          start = horizontalPadding,
          end = horizontalPadding,
          top = 20.dp,
          bottom = 96.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        item(key = "search_bar") {
          val searchDesc = stringResource(R.string.dashboard_search_content_desc)
          OutlinedTextField(
            value = uiState.searchQuery,
            onValueChange = onSearchQueryChange,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("dashboard_search_input")
              .semantics { contentDescription = searchDesc },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            placeholder = {
              Text(
                text = stringResource(R.string.dashboard_search_placeholder),
                style = MaterialTheme.typography.bodyLarge,
              )
            },
            leadingIcon = {
              Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            },
            trailingIcon = {
              if (uiState.searchQuery.isNotEmpty()) {
                IconButton(
                  onClick = onClearSearch,
                  modifier = Modifier.testTag("dashboard_search_clear_button"),
                ) {
                  Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.action_clear_search),
                  )
                }
              }
            },
            colors = OutlinedTextFieldDefaults.colors(
              focusedContainerColor = MaterialTheme.colorScheme.surface,
              unfocusedContainerColor = MaterialTheme.colorScheme.surface,
              focusedBorderColor = MaterialTheme.colorScheme.secondary,
              unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
          )
        }

        if (recoveryWithoutPassphraseNotice) {
          item(key = "recovery_without_passphrase_notice") {
            Surface(
              modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_recovery_backup_notice"),
              shape = MaterialTheme.shapes.medium,
              color = MaterialTheme.colorScheme.errorContainer,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
            ) {
              Column(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.Top,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(top = 2.dp),
                  )
                  Text(
                    text = stringResource(R.string.dashboard_recovery_backup_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                  )
                }
                androidx.compose.material3.Button(
                  onClick = onOpenBackupRecovery,
                  modifier = Modifier
                    .align(Alignment.End)
                    .heightIn(min = 48.dp)
                    .testTag("dashboard_recovery_backup_button"),
                  shape = MaterialTheme.shapes.medium,
                ) {
                  Text(text = stringResource(R.string.dashboard_recovery_backup_action))
                }
              }
            }
          }
        }

        if (importLockedNotice) {
          item(key = "import_locked_notice") {
            Surface(
              modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_import_locked_notice"),
              shape = MaterialTheme.shapes.medium,
              color = MaterialTheme.colorScheme.secondaryContainer,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = Icons.Outlined.WarningAmber,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.size(20.dp),
                )
                Text(
                  text = stringResource(R.string.import_locked_while_picker_open),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.weight(1f),
                )
                IconButton(
                  onClick = onDismissImportLockedNotice,
                  modifier = Modifier.testTag("dashboard_import_locked_dismiss"),
                ) {
                  Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.dashboard_action_dismiss),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                  )
                }
              }
            }
          }
        }

        uiState.transientBannerErrorRes?.let { errorRes ->
          item(key = "banner_error") {
            Surface(
              modifier = Modifier.fillMaxWidth(),
              shape = MaterialTheme.shapes.medium,
              color = MaterialTheme.colorScheme.errorContainer,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
            ) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = Icons.Outlined.ErrorOutline,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onErrorContainer,
                  modifier = Modifier.size(20.dp),
                )
                Text(
                  text = stringResource(errorRes),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onErrorContainer,
                  modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismissBannerError) {
                  Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.dashboard_action_dismiss),
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                  )
                }
              }
            }
          }
        }

        item(key = "filters_and_sort") {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              VaultCategory.entries.forEach { category ->
                val selected = uiState.selectedCategory == category
                FilterChip(
                  selected = selected,
                  onClick = { onSelectCategory(category) },
                  modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("category_chip_${category.name.lowercase()}"),
                  shape = MaterialTheme.shapes.small,
                  label = {
                    Text(
                      text = stringResource(category.labelRes),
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

            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              val countText = if (uiState.contentState is DashboardContentState.Ready) {
                if (filteredItems.size == 1) {
                  stringResource(R.string.dashboard_item_count_one, 1)
                } else {
                  stringResource(R.string.dashboard_item_count_many, filteredItems.size)
                }
              } else {
                ""
              }
              Text(
                text = countText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )

              Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                VaultSortOrder.entries.forEach { order ->
                  val selected = uiState.sortOrder == order
                  FilterChip(
                    selected = selected,
                    onClick = { onSelectSortOrder(order) },
                    modifier = Modifier
                      .heightIn(min = 48.dp)
                      .testTag("sort_chip_${order.name.lowercase()}"),
                    shape = MaterialTheme.shapes.small,
                    label = {
                      Text(
                        text = stringResource(order.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                      )
                    },
                    border = FilterChipDefaults.filterChipBorder(
                      enabled = true,
                      selected = selected,
                      borderColor = MaterialTheme.colorScheme.outlineVariant,
                      selectedBorderColor = MaterialTheme.colorScheme.primary,
                    ),
                    colors = FilterChipDefaults.filterChipColors(
                      containerColor = MaterialTheme.colorScheme.surface,
                      labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                      selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                      selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                  )
                }
              }
            }
          }
        }

        when (uiState.contentState) {
          DashboardContentState.Loading -> {
            item(key = "state_loading") {
              DashboardStatusCard {
                CircularProgressIndicator(
                  modifier = Modifier.size(28.dp),
                  strokeWidth = 2.5.dp,
                  color = MaterialTheme.colorScheme.secondary,
                )
                Text(
                  text = stringResource(R.string.dashboard_loading),
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }

          DashboardContentState.Error -> {
            item(key = "state_error") {
              DashboardStatusCard {
                Icon(
                  imageVector = Icons.Outlined.ErrorOutline,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.error,
                  modifier = Modifier.size(32.dp),
                )
                Text(
                  text = stringResource(R.string.dashboard_error_title),
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onSurface,
                  textAlign = TextAlign.Center,
                )
                Text(
                  text = stringResource(R.string.dashboard_error_body),
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center,
                )
                Button(
                  onClick = onRetryLoad,
                  modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("dashboard_retry_button"),
                ) {
                  Text(text = stringResource(R.string.dashboard_retry))
                }
              }
            }
          }

          is DashboardContentState.Ready -> {
            if (filteredItems.isEmpty()) {
              item(key = "state_empty") {
                val categoryLabel = stringResource(uiState.selectedCategory.labelRes)
                val emptyBody = when {
                  uiState.searchQuery.isNotBlank() ->
                    stringResource(R.string.dashboard_empty_search_body, categoryLabel)
                  uiState.selectedCategory != VaultCategory.ALL ->
                    stringResource(R.string.dashboard_empty_category_body, categoryLabel)
                  else -> stringResource(R.string.dashboard_empty_body)
                }
                DashboardStatusCard {
                  Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.size(56.dp),
                  ) {
                    Box(contentAlignment = Alignment.Center) {
                      Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(26.dp),
                      )
                    }
                  }
                  OfflineBadge()
                  Text(
                    text = stringResource(R.string.dashboard_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                  )
                  Text(
                    text = emptyBody,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                  )
                  if (uiState.searchQuery.isBlank() && uiState.selectedCategory != VaultCategory.NOTES) {
                    Button(
                      onClick = onImportFilesClick,
                      modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("dashboard_empty_import_button"),
                      colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                      ),
                    ) {
                      Icon(
                        imageVector = Icons.Outlined.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                      )
                      Spacer(modifier = Modifier.width(8.dp))
                      Text(text = stringResource(R.string.dashboard_action_import))
                    }
                  }
                }
              }
            } else {
              itemsIndexed(
                items = filteredItems,
                key = { _, item -> item.id },
              ) { _, item ->
                VaultItemRowCard(
                  item = item,
                  onClick = {
                    if (item.isDamaged) {
                      onDamagedItemClick(item)
                    } else {
                      onOpenItem(item)
                    }
                  },
                  onRenameClick = { onRequestRename(item) },
                  onDeleteClick = { onRequestDelete(item) },
                )
              }
            }
          }
        }

        item(key = "tools_header") {
          Spacer(modifier = Modifier.height(4.dp))
          EyebrowLabel(text = stringResource(R.string.dashboard_nav_section))
        }

        item(key = "tools_cards") {
          if (isWide) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              SectionCard(modifier = Modifier.weight(1f)) {
                DetailRow(
                  icon = Icons.Outlined.EditNote,
                  title = stringResource(R.string.dashboard_nav_note_editor),
                  subtitle = stringResource(R.string.dashboard_nav_note_editor_sub),
                  onClick = onNewNoteClick,
                  testTag = "dashboard_nav_note_editor",
                )
              }
              SectionCard(modifier = Modifier.weight(1f)) {
                DetailRow(
                  icon = Icons.Outlined.Backup,
                  title = stringResource(R.string.dashboard_nav_backup),
                  subtitle = stringResource(R.string.dashboard_nav_backup_sub),
                  onClick = onOpenBackupRecovery,
                  testTag = "dashboard_nav_backup",
                )
              }
              SectionCard(modifier = Modifier.weight(1f)) {
                DetailRow(
                  icon = Icons.Outlined.Security,
                  title = stringResource(R.string.dashboard_nav_settings),
                  subtitle = stringResource(R.string.dashboard_nav_settings_sub),
                  onClick = onOpenSecuritySettings,
                  testTag = "dashboard_nav_settings",
                )
              }
            }
          } else {
            SectionCard {
              DetailRow(
                icon = Icons.Outlined.EditNote,
                title = stringResource(R.string.dashboard_nav_note_editor),
                subtitle = stringResource(R.string.dashboard_nav_note_editor_sub),
                showDivider = true,
                onClick = onNewNoteClick,
                testTag = "dashboard_nav_note_editor",
              )
              DetailRow(
                icon = Icons.Outlined.Backup,
                title = stringResource(R.string.dashboard_nav_backup),
                subtitle = stringResource(R.string.dashboard_nav_backup_sub),
                showDivider = true,
                onClick = onOpenBackupRecovery,
                testTag = "dashboard_nav_backup",
              )
              DetailRow(
                icon = Icons.Outlined.Security,
                title = stringResource(R.string.dashboard_nav_settings),
                subtitle = stringResource(R.string.dashboard_nav_settings_sub),
                showDivider = showSwitchVault || showAddAnotherVault,
                onClick = onOpenSecuritySettings,
                testTag = "dashboard_nav_settings",
              )
              if (showSwitchVault) {
                DetailRow(
                  icon = Icons.Outlined.FolderOpen,
                  title = stringResource(R.string.action_switch_vault),
                  subtitle = stringResource(R.string.vault_stay_separate_note),
                  showDivider = showAddAnotherVault,
                  onClick = onSwitchVaultClick,
                  testTag = "dashboard_switch_vault",
                )
              }
              if (showAddAnotherVault) {
                DetailRow(
                  icon = Icons.Outlined.Add,
                  title = stringResource(R.string.action_add_another_vault),
                  subtitle = stringResource(R.string.create_vault_add_missing_hint),
                  showDivider = false,
                  onClick = onAddAnotherVaultClick,
                  testTag = "dashboard_add_another_vault",
                )
              }
            }
          }
        }
      }
    }
  }

  if (uiState.isAddSheetOpen) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { onSetAddSheetOpen(false) },
      sheetState = sheetState,
      containerColor = MaterialTheme.colorScheme.surface,
      contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.add_sheet_title),
              style = MaterialTheme.typography.titleLarge,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text = vaultLabel?.let { stringResource(R.string.import_sheet_vault_note, it) }
                ?: stringResource(R.string.add_sheet_subtitle),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Spacer(modifier = Modifier.width(8.dp))
          IconButton(
            onClick = { onSetAddSheetOpen(false) },
            modifier = Modifier.testTag("add_sheet_close_button"),
          ) {
            Icon(
              imageVector = Icons.Outlined.Close,
              contentDescription = stringResource(R.string.action_close_sheet),
            )
          }
        }

        SectionCard {
          DetailRow(
            icon = Icons.Outlined.UploadFile,
            title = stringResource(R.string.dashboard_action_import),
            subtitle = stringResource(R.string.add_sheet_import_sub),
            showDivider = true,
            onClick = {
              onSetAddSheetOpen(false)
              onImportFilesClick()
            },
            testTag = "sheet_import_files",
          )
          DetailRow(
            icon = Icons.Outlined.EditNote,
            title = stringResource(R.string.dashboard_nav_note_editor),
            subtitle = stringResource(R.string.dashboard_nav_note_editor_sub),
            showDivider = true,
            onClick = {
              onSetAddSheetOpen(false)
              onNewNoteClick()
            },
            testTag = "sheet_open_note_editor",
          )
          DetailRow(
            icon = Icons.Outlined.Backup,
            title = stringResource(R.string.dashboard_nav_backup),
            subtitle = stringResource(R.string.dashboard_nav_backup_sub),
            showDivider = false,
            onClick = {
              onSetAddSheetOpen(false)
              onOpenBackupRecovery()
            },
            testTag = "sheet_open_backup",
          )
        }
      }
    }
  }

  uiState.importBatch?.let { batch ->
    ImportBatchDialog(
      batch = batch,
      onCancel = onCancelImport,
      onDismiss = onDismissImportSummary,
    )
  }

  if (uiState.renameTarget != null) {
    RenameItemDialog(
      input = uiState.renameInput,
      hasError = uiState.renameError,
      isMutating = uiState.isMutating,
      onInputChange = onRenameInputChange,
      onConfirm = onConfirmRename,
      onDismiss = onDismissRename,
    )
  }

  uiState.deleteTarget?.let { target ->
    DeleteItemDialog(
      item = target,
      isMutating = uiState.isMutating,
      onConfirm = onConfirmDelete,
      onDismiss = onDismissDelete,
    )
  }

  uiState.damagedTarget?.let { target ->
    DamagedItemDialog(
      item = target,
      onDelete = {
        onDismissDamagedDialog()
        onRequestDelete(target)
      },
      onDismiss = onDismissDamagedDialog,
    )
  }
}

@Composable
private fun DashboardStatusCard(content: @Composable () -> Unit) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp, vertical = 32.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      content()
    }
  }
}

@Composable
private fun VaultItemRowCard(
  item: DashboardVaultItem,
  onClick: () -> Unit,
  onRenameClick: () -> Unit,
  onDeleteClick: () -> Unit,
) {
  var menuExpanded by remember { mutableStateOf(false) }
  val typeLabel = stringResource(typeLabelRes(item.metadata.mimeType, item.metadata.type))
  val formattedDate = remember(item.metadata.createdAtEpochMs) {
    DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault())
      .format(Date(item.metadata.createdAtEpochMs))
  }
  val sizeText = remember(item.metadata.plaintextSizeBytes) {
    ByteSizeFormatter.format(item.metadata.plaintextSizeBytes)
  }

  // Generic type icons only — never decode or render thumbnails on the dashboard.
  val icon = when {
    item.isDamaged -> Icons.Outlined.WarningAmber
    item.metadata.type == VaultItemType.IMAGE -> Icons.Outlined.Image
    item.metadata.type == VaultItemType.NOTE -> Icons.Outlined.EditNote
    else -> Icons.Outlined.Description
  }
  val iconTint = if (item.isDamaged) {
    MaterialTheme.colorScheme.error
  } else {
    MaterialTheme.colorScheme.primary
  }
  val iconContainerColor = if (item.isDamaged) {
    MaterialTheme.colorScheme.errorContainer
  } else {
    MaterialTheme.colorScheme.surfaceContainer
  }

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("vault_item_card_${item.id}")
      .clickable(onClick = onClick),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(
      width = 1.dp,
      color = if (item.isDamaged) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
      } else {
        MaterialTheme.colorScheme.outlineVariant
      },
    ),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 68.dp)
        .padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Surface(
        modifier = Modifier.size(44.dp),
        shape = MaterialTheme.shapes.small,
        color = iconContainerColor,
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(22.dp),
          )
        }
      }

      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = item.metadata.name,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          if (item.isDamaged) {
            Surface(
              shape = MaterialTheme.shapes.extraSmall,
              color = MaterialTheme.colorScheme.errorContainer,
            ) {
              Text(
                text = stringResource(R.string.dashboard_item_damaged_badge),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
              )
            }
          }
        }
        Text(
          text = "$typeLabel · $sizeText · $formattedDate",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      Box {
        IconButton(
          onClick = { menuExpanded = true },
          modifier = Modifier.testTag("vault_item_menu_${item.id}"),
        ) {
          Icon(
            imageVector = Icons.Outlined.MoreVert,
            contentDescription = stringResource(R.string.dashboard_item_menu_cd, item.metadata.name),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        DropdownMenu(
          expanded = menuExpanded,
          onDismissRequest = { menuExpanded = false },
        ) {
          DropdownMenuItem(
            text = { Text(stringResource(R.string.dashboard_item_action_rename)) },
            leadingIcon = {
              Icon(imageVector = Icons.Outlined.DriveFileRenameOutline, contentDescription = null)
            },
            onClick = {
              menuExpanded = false
              onRenameClick()
            },
          )
          DropdownMenuItem(
            text = {
              Text(
                text = stringResource(R.string.dashboard_item_action_delete),
                color = MaterialTheme.colorScheme.error,
              )
            },
            leadingIcon = {
              Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
              )
            },
            onClick = {
              menuExpanded = false
              onDeleteClick()
            },
          )
        }
      }
    }
  }
}

private fun typeLabelRes(mimeType: String, itemType: VaultItemType): Int = when (mimeType) {
  "application/pdf" -> R.string.dashboard_item_type_pdf
  "image/jpeg" -> R.string.dashboard_item_type_jpeg
  "image/png" -> R.string.dashboard_item_type_png
  "image/webp" -> R.string.dashboard_item_type_webp
  "text/plain" -> R.string.dashboard_item_type_text
  else -> when (itemType) {
    VaultItemType.DOCUMENT -> R.string.dashboard_item_type_document
    VaultItemType.IMAGE -> R.string.dashboard_item_type_image
    VaultItemType.NOTE -> R.string.dashboard_item_type_note
  }
}
