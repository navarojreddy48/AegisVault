package com.aegisvault.app.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.GridView
import com.aegisvault.app.ui.components.PhotoGridCell
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DamagedItemDialog
import com.aegisvault.app.ui.components.DeleteItemDialog
import com.aegisvault.app.ui.components.FolderFilterRow
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassDialogSurfaceModifier
import com.aegisvault.app.ui.components.GlassIconTile
import com.aegisvault.app.ui.components.ImportBatchDialog
import com.aegisvault.app.ui.components.OrganizerActions
import com.aegisvault.app.ui.components.OrganizerMessageBanner
import com.aegisvault.app.ui.components.RenameItemDialog
import com.aegisvault.app.ui.components.VaultItemRowCard
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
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
import com.aegisvault.app.ui.viewmodel.VaultSortOrder
import com.aegisvault.app.vault.DashboardVaultItem

@Composable
fun CategoryScreen(
  category: VaultCategory,
  uiState: VaultDashboardUiState,
  initialScrollIndex: Int = 0,
  initialScrollOffset: Int = 0,
  onSaveScrollPosition: (index: Int, offset: Int) -> Unit = { _, _ -> },
  onNavigateBack: () -> Unit,
  onSelectSortOrder: (VaultSortOrder) -> Unit,
  onAddClick: () -> Unit,
  onCancelImport: () -> Unit,
  onDismissImportSummary: () -> Unit,
  onRemoveOriginals: () -> Unit = {},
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
  onShareItem: (DashboardVaultItem) -> Unit = {},
  onLockVault: () -> Unit,
  organizer: OrganizerUiState = OrganizerUiState(),
  organizerActions: OrganizerActions? = null,
  canMoveToOtherVault: Boolean = false,
  photoGrid: Boolean = false,
  onPhotoGridChange: ((Boolean) -> Unit)? = null,
) {
  val showGrid = photoGrid && category == VaultCategory.IMAGES
  val selection = organizer.selection
  val selecting = selection.isNotEmpty()
  BackHandler(enabled = selecting) { organizerActions?.clearSelection() }
  var sortMenuExpanded by remember { mutableStateOf(false) }
  val activeSort = uiState.sortOrderFor(category)
  val categoryItems = remember(uiState.contentState, uiState.categorySortOrders, uiState.usageTimes, category, organizer.categoryFilter) {
    uiState.itemsForCategory(category, organizer.categoryFilter)
  }
  val listState = rememberLazyListState(
    initialFirstVisibleItemIndex = initialScrollIndex,
    initialFirstVisibleItemScrollOffset = initialScrollOffset,
  )

  DisposableEffect(listState, onSaveScrollPosition) {
    onDispose {
      onSaveScrollPosition(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
    }
  }

  val fabContentDesc = when (category) {
    VaultCategory.NOTES -> stringResource(R.string.category_add_note_cd)
    VaultCategory.IMAGES -> stringResource(R.string.category_add_images_cd)
    VaultCategory.DOCUMENTS -> stringResource(R.string.category_add_documents_cd)
    VaultCategory.VIDEOS -> stringResource(R.string.category_add_videos_cd)
    VaultCategory.LOGINS -> stringResource(R.string.login_new_title)
  }

  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        if (selecting && organizerActions != null) {
          SelectionTopBar(
            selectedItems = categoryItems.filter { it.id in selection },
            allIds = categoryItems.map { it.id }.toSet(),
            canMoveToOtherVault = canMoveToOtherVault,
            actions = organizerActions,
            onRename = { item ->
              organizerActions.clearSelection()
              onRequestRename(item)
            },
            onShare = { item ->
              organizerActions.clearSelection()
              onShareItem(item)
            },
          )
        } else AegisTopAppBar(
          title = stringResource(category.labelRes),
          onNavigateBack = onNavigateBack,
          onLockClick = onLockVault,
          extraActions = {
            if (category == VaultCategory.IMAGES && onPhotoGridChange != null) {
              IconButton(
                onClick = { onPhotoGridChange(!photoGrid) },
                modifier = Modifier.testTag("category_layout_button"),
              ) {
                Icon(
                  imageVector = if (photoGrid) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                  contentDescription = stringResource(if (photoGrid) R.string.category_show_list else R.string.category_show_grid),
                )
              }
            }
            Box {
              IconButton(
                onClick = { sortMenuExpanded = true },
                modifier = Modifier.testTag("category_sort_button"),
              ) {
                Icon(
                  imageVector = Icons.AutoMirrored.Outlined.Sort,
                  contentDescription = stringResource(R.string.category_sort_cd),
                )
              }
              DropdownMenu(
                expanded = sortMenuExpanded,
                onDismissRequest = { sortMenuExpanded = false },
                containerColor = AegisDialogSurface,
                modifier = GlassDialogSurfaceModifier(MaterialTheme.shapes.medium),
              ) {
                VaultSortOrder.entries.forEach { order ->
                  DropdownMenuItem(
                    text = {
                      Text(
                        text = stringResource(order.labelRes),
                        color = if (activeSort == order) {
                          MaterialTheme.colorScheme.secondary
                        } else {
                          MaterialTheme.colorScheme.onSurface
                        },
                      )
                    },
                    trailingIcon = {
                      if (activeSort == order) {
                        Icon(
                          imageVector = Icons.Outlined.Check,
                          contentDescription = null,
                          tint = MaterialTheme.colorScheme.secondary,
                        )
                      }
                    },
                    onClick = {
                      sortMenuExpanded = false
                      onSelectSortOrder(order)
                    },
                    modifier = Modifier.testTag("sort_option_${order.name.lowercase()}"),
                  )
                }
              }
            }
          },
        )
      },
      floatingActionButton = {
        if (!selecting) Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        if (organizerActions != null && (category == VaultCategory.IMAGES || category == VaultCategory.DOCUMENTS)) {
          SmallFloatingActionButton(
            onClick = organizerActions::openCamera,
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier
              .size(48.dp)
              .testTag("category_camera_fab"),
          ) {
            Icon(Icons.Outlined.CameraAlt, stringResource(R.string.camera_title))
          }
        }
        FloatingActionButton(
          onClick = onAddClick,
          shape = CircleShape,
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary,
          modifier = Modifier
            .size(56.dp)
            .testTag("category_add_fab"),
        ) {
          Icon(
            imageVector = Icons.Outlined.Add,
            contentDescription = fabContentDesc,
          )
        }
        }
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
        val gridColumns = (minOf(maxWidth, 840.dp) / 120.dp).toInt().coerceAtLeast(3)

        LazyColumn(
          state = listState,
          modifier = Modifier
            .widthIn(max = 840.dp)
            .fillMaxSize()
            .testTag("category_items_list"),
          contentPadding = PaddingValues(
            start = horizontalPadding,
            end = horizontalPadding,
            top = 18.dp,
            bottom = 160.dp,
          ),
          verticalArrangement = Arrangement.spacedBy(if (showGrid) 8.dp else 12.dp),
        ) {
          uiState.transientBannerErrorRes?.let { errorRes ->
            item(key = "category_banner_error") {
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

          if (organizerActions != null) {
            organizer.message?.let { message ->
              item(key = "organizer_message") {
                OrganizerMessageBanner(message, organizerActions::dismissMessage)
              }
            }
            if (!selecting) {
              item(key = "folder_filters") {
                FolderFilterRow(
                  folders = organizer.folders,
                  filter = organizer.categoryFilter,
                  onSelect = organizerActions::setCategoryFilter,
                  onOpenDialog = organizerActions::openDialog,
                )
              }
            }
          }

          if (category == VaultCategory.VIDEOS) {
            item(key = "category_videos_limit_note") {
              GlassCard(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(18.dp),
                  )
                  Text(
                    text = stringResource(R.string.category_videos_limit_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("category_videos_limit_note"),
                  )
                }
              }
            }
          }

          when (uiState.contentState) {
            DashboardContentState.Loading -> {
              item(key = "category_loading") {
                CategoryStatusCard {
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
              item(key = "category_error") {
                CategoryStatusCard {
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
                    testTag = "category_retry_button",
                  )
                }
              }
            }

            is DashboardContentState.Ready -> {
              if (categoryItems.isEmpty() && organizer.categoryFilter != ItemFilter.All) {
                item(key = "category_filter_empty") {
                  CategoryStatusCard {
                    Text(
                      text = stringResource(R.string.filter_empty),
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      textAlign = TextAlign.Center,
                    )
                  }
                }
              } else if (categoryItems.isEmpty()) {
                item(key = "category_empty") {
                  val (icon, tint, titleRes, bodyRes) = when (category) {
                    VaultCategory.NOTES -> EmptyMeta(
                      Icons.Outlined.EditNote,
                      AegisTypeNote,
                      R.string.category_notes_empty_title,
                      R.string.category_notes_empty_body,
                    )
                    VaultCategory.IMAGES -> EmptyMeta(
                      Icons.Outlined.Image,
                      AegisTypeImage,
                      R.string.category_images_empty_title,
                      R.string.category_images_empty_body,
                    )
                    VaultCategory.DOCUMENTS -> EmptyMeta(
                      Icons.Outlined.Description,
                      AegisTypeDocument,
                      R.string.category_documents_empty_title,
                      R.string.category_documents_empty_body,
                    )
                    VaultCategory.VIDEOS -> EmptyMeta(
                      Icons.Outlined.Videocam,
                      AegisTypeVideo,
                      R.string.category_videos_empty_title,
                      R.string.category_videos_empty_body,
                    )
                    VaultCategory.LOGINS -> EmptyMeta(
                      Icons.Outlined.Key,
                      AegisTypeText,
                      R.string.category_logins_empty_title,
                      R.string.category_logins_empty_body,
                    )
                  }
                  CategoryStatusCard {
                    GlassIconTile(
                      icon = icon,
                      tint = tint,
                      size = 56.dp,
                      iconSize = 26.dp,
                    )
                    Text(
                      text = stringResource(titleRes),
                      style = MaterialTheme.typography.titleMedium,
                      color = MaterialTheme.colorScheme.onSurface,
                      textAlign = TextAlign.Center,
                    )
                    Text(
                      text = stringResource(bodyRes),
                      style = MaterialTheme.typography.bodyMedium,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      textAlign = TextAlign.Center,
                    )
                  }
                }
              } else if (showGrid) {
                items(
                  items = categoryItems.chunked(gridColumns),
                  key = { rowItems -> rowItems.first().id },
                ) { rowItems ->
                  Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { item ->
                      if (organizerActions != null) {
                        LaunchedEffect(item.id, organizerActions) { organizerActions.loadThumbnail(item) }
                      }
                      PhotoGridCell(
                        item = item,
                        thumbnail = organizer.thumbnails[item.id],
                        selectionMode = selecting,
                        selected = item.id in selection,
                        onLongClick = organizerActions?.let { actions -> { actions.toggleSelected(item.id) } },
                        onClick = {
                          if (selecting) {
                            organizerActions?.toggleSelected(item.id)
                          } else if (item.isDamaged) {
                            onDamagedItemClick(item)
                          } else {
                            onOpenItem(item)
                          }
                        },
                        modifier = Modifier.weight(1f),
                      )
                    }
                    repeat(gridColumns - rowItems.size) { Spacer(Modifier.weight(1f)) }
                  }
                }
              } else {
                itemsIndexed(
                  items = categoryItems,
                  key = { _, item -> item.id },
                ) { _, item ->
                  if (organizerActions != null) {
                    LaunchedEffect(item.id, organizerActions) { organizerActions.loadThumbnail(item) }
                  }
                  VaultItemRowCard(
                    item = item,
                    thumbnail = organizer.thumbnails[item.id],
                    selectionMode = selecting,
                    selected = item.id in selection,
                    onLongClick = organizerActions?.let { actions -> { actions.toggleSelected(item.id) } },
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
                      if (selecting) {
                        organizerActions?.toggleSelected(item.id)
                      } else if (item.isDamaged) {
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
            }
          }
        }
      }
    }
  }

  uiState.importBatch?.let { batch ->
    ImportBatchDialog(
      batch = batch,
      onCancel = onCancelImport,
      onDismiss = onDismissImportSummary,
      onRemoveOriginals = onRemoveOriginals,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
  selectedItems: List<DashboardVaultItem>,
  allIds: Set<String>,
  canMoveToOtherVault: Boolean,
  actions: OrganizerActions,
  onRename: (DashboardVaultItem) -> Unit,
  onShare: (DashboardVaultItem) -> Unit,
) {
  var menuExpanded by remember { mutableStateOf(false) }
  val ids = selectedItems.map { it.id }.toSet()
  val allPinned = selectedItems.isNotEmpty() && selectedItems.all { it.metadata.isPinned }
  val single = selectedItems.singleOrNull()
  val allFavourite = selectedItems.isNotEmpty() && selectedItems.all { it.metadata.isFavourite }

  @Composable
  fun entry(textRes: Int, tag: String, onClick: () -> Unit) {
    DropdownMenuItem(
      text = { Text(stringResource(textRes)) },
      onClick = {
        menuExpanded = false
        onClick()
      },
      modifier = Modifier.testTag(tag),
    )
  }

  TopAppBar(
    title = {
      Text(
        text = stringResource(R.string.selection_count, ids.size),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.testTag("selection_count"),
      )
    },
    navigationIcon = {
      IconButton(onClick = actions::clearSelection) {
        Icon(Icons.Outlined.Close, stringResource(R.string.selection_clear))
      }
    },
    actions = {
      IconButton(onClick = { actions.select(allIds) }) {
        Icon(Icons.Outlined.SelectAll, stringResource(R.string.selection_all))
      }
      IconButton(
        onClick = { actions.openDialog(OrganizerDialog.TrashItems(ids)) },
        modifier = Modifier.testTag("selection_trash"),
      ) {
        Icon(Icons.Outlined.DeleteOutline, stringResource(R.string.action_move_to_trash))
      }
      Box {
        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.testTag("selection_menu")) {
          Icon(Icons.Outlined.MoreVert, stringResource(R.string.selection_more))
        }
        DropdownMenu(
          expanded = menuExpanded,
          onDismissRequest = { menuExpanded = false },
          containerColor = AegisDialogSurface,
        ) {
          if (single != null) {
            entry(R.string.action_details, "selection_details") {
              actions.openDialog(OrganizerDialog.Details(single.metadata))
            }
            entry(R.string.dashboard_item_action_rename, "selection_rename") { onRename(single) }
            if (!single.isDamaged) entry(R.string.share_action, "selection_share") { onShare(single) }
          }
          entry(if (allPinned) R.string.action_unpin else R.string.action_pin, "selection_pin") {
            actions.setPinned(ids, !allPinned)
          }
          entry(
            if (allFavourite) R.string.action_remove_favourite else R.string.action_add_favourite,
            "selection_favourite",
          ) { actions.setFavourite(ids, !allFavourite) }
          entry(R.string.action_move_to_folder, "selection_folder") {
            actions.openDialog(OrganizerDialog.ChooseFolder(ids))
          }
          if (canMoveToOtherVault) {
            entry(R.string.action_move_to_vault, "selection_vault") {
              actions.openDialog(OrganizerDialog.MoveToVault(ids))
            }
          }
          entry(R.string.action_export_selected, "selection_export") {
            actions.openDialog(OrganizerDialog.ExportItems(ids))
          }
        }
      }
    },
    colors = TopAppBarDefaults.topAppBarColors(
      containerColor = AegisDialogSurface,
      titleContentColor = MaterialTheme.colorScheme.onBackground,
      navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
      actionIconContentColor = MaterialTheme.colorScheme.onBackground,
    ),
  )
}

private data class EmptyMeta(
  val icon: androidx.compose.ui.graphics.vector.ImageVector,
  val tint: Color,
  val titleRes: Int,
  val bodyRes: Int,
)

@Composable
private fun CategoryStatusCard(content: @Composable () -> Unit) {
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
