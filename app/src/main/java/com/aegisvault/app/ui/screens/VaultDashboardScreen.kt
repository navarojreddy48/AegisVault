package com.aegisvault.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.BackupReminderRow
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DamagedItemDialog
import com.aegisvault.app.ui.components.DeleteItemDialog
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.FolderFilterRow
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassIconTile
import com.aegisvault.app.ui.components.GlassTextField
import com.aegisvault.app.ui.components.OrganizerActions
import com.aegisvault.app.ui.components.OrganizerMessageBanner
import com.aegisvault.app.ui.components.RenameItemDialog
import com.aegisvault.app.ui.components.SectionCard
import com.aegisvault.app.ui.components.ShareGrantActiveBanner
import com.aegisvault.app.ui.components.VaultItemRowCard
import com.aegisvault.app.ui.components.aegisGlassBorderStroke
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.theme.AegisButtonShape
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisGlassFillMid
import com.aegisvault.app.ui.theme.AegisTypeDocument
import com.aegisvault.app.ui.theme.AegisTypeImage
import com.aegisvault.app.ui.theme.AegisTypeNote
import com.aegisvault.app.ui.theme.AegisTypeText
import com.aegisvault.app.ui.theme.AegisTypeVideo
import com.aegisvault.app.ui.viewmodel.DashboardContentState
import com.aegisvault.app.ui.viewmodel.ItemFilter
import com.aegisvault.app.ui.viewmodel.OrganizerDialog
import com.aegisvault.app.ui.viewmodel.OrganizerUiState
import com.aegisvault.app.ui.viewmodel.VaultDashboardUiState
import com.aegisvault.app.vault.ByteSizeFormatter
import com.aegisvault.app.vault.DashboardVaultItem

@Composable
fun VaultDashboardScreen(
  uiState: VaultDashboardUiState,
  vaultLabel: String? = null,
  importLockedNotice: Boolean = false,
  onDismissImportLockedNotice: () -> Unit = {},
  recoveryWithoutPassphraseNotice: Boolean = false,
  shareGrantActive: Boolean = false,
  onStopSharing: () -> Unit = {},
  onShareItem: (DashboardVaultItem) -> Unit = {},
  onSearchQueryChange: (String) -> Unit,
  onClearSearch: () -> Unit,
  onOpenCategory: (VaultCategory) -> Unit,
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
  onOpenItem: (DashboardVaultItem) -> Unit,
  onOpenBackupRecovery: () -> Unit,
  onOpenSettings: () -> Unit,
  onLockVault: () -> Unit,
  organizer: OrganizerUiState = OrganizerUiState(),
  organizerActions: OrganizerActions? = null,
) {
  val isSearching = uiState.searchQuery.isNotBlank()
  val isFiltering = !isSearching && organizer.homeFilter != ItemFilter.All
  val searchResults = remember(
    uiState.contentState,
    uiState.searchQuery,
    uiState.usageTimes,
    organizer.contentMatchIds,
    organizer.homeFilter,
  ) {
    when {
      isSearching -> uiState.searchResults(organizer.contentMatchIds)
      isFiltering -> uiState.itemsForFilter(organizer.homeFilter)
      else -> emptyList()
    }
  }
  BackHandler(enabled = isFiltering) { organizerActions?.setHomeFilter(ItemFilter.All) }

  // Pressing Back while searching clears the search and returns to the category tiles.
  BackHandler(enabled = isSearching) {
    onClearSearch()
  }

  val privateVaultName = stringResource(R.string.vault_label_private)
  val everydayVaultName = stringResource(R.string.vault_label_everyday)
  val displayVaultName = vaultLabel ?: everydayVaultName
  val isFortress = displayVaultName == privateVaultName
  val protectionSubtitle = stringResource(
    if (isFortress) R.string.vault_label_private_desc else R.string.vault_label_everyday_desc,
  )

  val resolvedTitle = vaultLabel?.let { stringResource(R.string.dashboard_title_vault, it) }
    ?: stringResource(R.string.dashboard_title)

  val totalItems = (uiState.contentState as? DashboardContentState.Ready)?.items
  val totalBytes = remember(totalItems) {
    totalItems?.sumOf { it.metadata.plaintextSizeBytes.coerceAtLeast(0L) } ?: 0L
  }
  val fontScale = LocalDensity.current.fontScale

  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = resolvedTitle,
          onSettingsClick = onOpenSettings,
          settingsContentDescription = stringResource(R.string.settings_open_content_desc),
          onLockClick = onLockVault,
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
        val useSingleColumn = maxWidth < 340.dp || fontScale >= 1.5f
        val horizontalPadding = if (isWide) 32.dp else 20.dp

        LazyColumn(
          modifier = Modifier
            .widthIn(max = 840.dp)
            .fillMaxSize()
            .testTag("dashboard_items_list"),
          contentPadding = PaddingValues(
            start = horizontalPadding,
            end = horizontalPadding,
            top = 18.dp,
            bottom = 32.dp,
          ),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          // 1. Vault card and real item count / size line
          item(key = "vault_identity_card") {
            GlassCard(
              modifier = Modifier.testTag("dashboard_vault_card"),
              contentPadding = PaddingValues(16.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
              ) {
                GlassIconTile(
                  icon = if (isFortress) Icons.Outlined.Shield else Icons.Outlined.Lock,
                  tint = MaterialTheme.colorScheme.primary,
                  size = 48.dp,
                  iconSize = 24.dp,
                )
                Column(
                  modifier = Modifier.weight(1f),
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Text(
                    text = displayVaultName,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                  Text(
                    text = protectionSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }

          if (totalItems != null) {
            item(key = "vault_summary_line") {
              val countText = if (totalItems.size == 1) {
                stringResource(R.string.dashboard_item_count_one, 1)
              } else {
                stringResource(R.string.dashboard_item_count_many, totalItems.size)
              }
              val sizeText = remember(totalBytes) { ByteSizeFormatter.format(totalBytes) }
              Text(
                text = stringResource(R.string.dashboard_summary_items_size, countText, sizeText),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                  .padding(horizontal = 4.dp)
                  .testTag("dashboard_summary_line"),
              )
            }
          }

          if (!totalItems.isNullOrEmpty()) {
            item(key = "backup_reminder") {
              BackupReminderRow(items = totalItems, record = uiState.backupRecord, onClick = onOpenBackupRecovery)
            }
          }

          // 2. Existing notices
          if (shareGrantActive) {
            item(key = "share_active_banner") {
              ShareGrantActiveBanner(onStopSharing = onStopSharing)
            }
          }

          if (recoveryWithoutPassphraseNotice) {
            item(key = "recovery_without_passphrase_notice") {
              Surface(
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("dashboard_recovery_backup_notice"),
                shape = AegisCardShape,
                color = MaterialTheme.colorScheme.errorContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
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
                  Button(
                    onClick = onOpenBackupRecovery,
                    modifier = Modifier
                      .align(Alignment.End)
                      .heightIn(min = 48.dp)
                      .testTag("dashboard_recovery_backup_button"),
                    shape = AegisButtonShape,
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
                shape = AegisCardShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                border = aegisGlassBorderStroke(topColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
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
                shape = AegisCardShape,
                color = MaterialTheme.colorScheme.errorContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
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

          // 3. Search field
          item(key = "search_bar") {
            val searchDesc = stringResource(R.string.dashboard_search_content_desc)
            GlassTextField(
              value = uiState.searchQuery,
              onValueChange = onSearchQueryChange,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_search_input")
                .semantics { contentDescription = searchDesc },
              singleLine = true,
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
            )
          }

          if (organizerActions != null) {
            organizer.message?.let { message ->
              item(key = "organizer_message") {
                OrganizerMessageBanner(message, organizerActions::dismissMessage)
              }
            }
            if (!isSearching) {
              item(key = "folder_filters") {
                FolderFilterRow(
                  folders = organizer.folders,
                  filter = organizer.homeFilter,
                  onSelect = organizerActions::setHomeFilter,
                  onOpenDialog = organizerActions::openDialog,
                )
              }
            }
            if (isSearching && organizer.isSearchingNotes) {
              item(key = "searching_notes") {
                Text(
                  text = stringResource(R.string.search_notes_running),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }

          // 4. Category tiles OR search results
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
                  GlassButton(
                    text = stringResource(R.string.dashboard_retry),
                    onClick = onRetryLoad,
                    isPrimary = true,
                    testTag = "dashboard_retry_button",
                  )
                }
              }
            }

            is DashboardContentState.Ready -> {
              if (isSearching || isFiltering) {
                if (searchResults.isEmpty() && isFiltering) {
                  item(key = "filter_empty") {
                    DashboardStatusCard {
                      Text(
                        text = stringResource(R.string.filter_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                      )
                    }
                  }
                } else if (searchResults.isEmpty() && organizer.isSearchingNotes) {
                  // The "Searching inside notes" line is shown above until the search ends.
                } else if (searchResults.isEmpty()) {
                  item(key = "search_empty") {
                    DashboardStatusCard {
                      GlassIconTile(
                        icon = Icons.Outlined.Search,
                        tint = MaterialTheme.colorScheme.primary,
                        size = 52.dp,
                        iconSize = 24.dp,
                      )
                      Text(
                        text = stringResource(R.string.dashboard_search_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                      )
                      Text(
                        text = stringResource(R.string.dashboard_search_empty_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                      )
                    }
                  }
                } else {
                  itemsIndexed(
                    items = searchResults,
                    key = { _, item -> item.id },
                  ) { _, item ->
                    if (organizerActions != null) {
                      LaunchedEffect(item.id, organizerActions) { organizerActions.loadThumbnail(item) }
                    }
                    VaultItemRowCard(
                      item = item,
                      thumbnail = organizer.thumbnails[item.id],
                      onFavouriteClick = organizerActions?.let { actions ->
                        { actions.setFavourite(setOf(item.id), !item.metadata.isFavourite) }
                      },
                      onMoveToFolderClick = organizerActions?.let { actions ->
                        { actions.openDialog(OrganizerDialog.ChooseFolder(setOf(item.id))) }
                      },
                      onPinClick = organizerActions?.let { actions ->
                        { actions.setPinned(setOf(item.id), !item.metadata.isPinned) }
                      },
                      onDetailsClick = organizerActions?.let { actions ->
                        { actions.openDialog(OrganizerDialog.Details(item.metadata)) }
                      },
                      onClick = {
                        if (item.isDamaged) {
                          onDamagedItemClick(item)
                        } else {
                          onOpenItem(item)
                        }
                      },
                      onRenameClick = { onRequestRename(item) },
                      onDeleteClick = { onRequestDelete(item) },
                      onShareClick = if (!item.isDamaged) ({ onShareItem(item) }) else null,
                    )
                  }
                }
              } else {
                item(key = "category_tiles_grid") {
                  val categories = VaultCategory.entries
                  if (useSingleColumn) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                      categories.forEach { category ->
                        CategoryTileCard(
                          category = category,
                          itemCount = uiState.countFor(category),
                          onClick = { onOpenCategory(category) },
                          modifier = Modifier.fillMaxWidth(),
                        )
                      }
                    }
                  } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                      categories.chunked(2).forEach { rowCategories ->
                        Row(
                          modifier = Modifier.fillMaxWidth(),
                          horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                          rowCategories.forEach { category ->
                            CategoryTileCard(
                              category = category,
                              itemCount = uiState.countFor(category),
                              onClick = { onOpenCategory(category) },
                              modifier = Modifier.weight(1f),
                            )
                          }
                          if (rowCategories.size == 1) {
                            BoxWithConstraints(modifier = Modifier.weight(1f)) {}
                          }
                        }
                      }
                    }
                  }
                }
                if (organizerActions != null) {
                  item(key = "trash_row") {
                    SectionCard {
                      DetailRow(
                        icon = Icons.Outlined.DeleteOutline,
                        title = stringResource(R.string.trash_title),
                        subtitle = if (organizer.trash.isEmpty()) {
                          stringResource(R.string.trash_empty_body)
                        } else {
                          pluralStringResource(R.plurals.trash_count, organizer.trash.size, organizer.trash.size)
                        },
                        onClick = organizerActions::openTrash,
                        testTag = "dashboard_open_trash",
                      )
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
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
private fun CategoryTileCard(
  category: VaultCategory,
  itemCount: Int,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val icon: ImageVector
  val tint: Color
  when (category) {
    VaultCategory.NOTES -> {
      icon = Icons.Outlined.EditNote
      tint = AegisTypeNote
    }
    VaultCategory.IMAGES -> {
      icon = Icons.Outlined.Image
      tint = AegisTypeImage
    }
    VaultCategory.DOCUMENTS -> {
      icon = Icons.Outlined.Description
      tint = AegisTypeDocument
    }
    VaultCategory.VIDEOS -> {
      icon = Icons.Outlined.Videocam
      tint = AegisTypeVideo
    }
    VaultCategory.LOGINS -> {
      icon = Icons.Outlined.Key
      tint = AegisTypeText
    }
  }
  val countLabel = if (itemCount == 1) {
    stringResource(R.string.dashboard_item_count_one, 1)
  } else {
    stringResource(R.string.dashboard_item_count_many, itemCount)
  }

  Surface(
    modifier = modifier
      .heightIn(min = 128.dp)
      .testTag("home_category_tile_${category.name.lowercase()}")
      .clickable(onClick = onClick),
    shape = AegisCardShape,
    color = AegisGlassFillMid,
    border = aegisGlassBorderStroke(),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(18.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
      horizontalAlignment = Alignment.Start,
    ) {
      GlassIconTile(
        icon = icon,
        tint = tint,
        size = 48.dp,
        iconSize = 24.dp,
      )
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = stringResource(category.labelRes),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = countLabel,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun DashboardStatusCard(content: @Composable () -> Unit) {
  GlassCard(contentPadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp)) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      content()
    }
  }
}
