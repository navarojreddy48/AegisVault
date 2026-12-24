package com.aegisvault.app.ui.screens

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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassDialogSurfaceModifier
import com.aegisvault.app.ui.components.GlassIconTile
import com.aegisvault.app.ui.components.ImportBatchDialog
import com.aegisvault.app.ui.components.RenameItemDialog
import com.aegisvault.app.ui.components.VaultItemRowCard
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisTypeDocument
import com.aegisvault.app.ui.theme.AegisTypeImage
import com.aegisvault.app.ui.theme.AegisTypeNote
import com.aegisvault.app.ui.theme.AegisTypeVideo
import com.aegisvault.app.ui.viewmodel.DashboardContentState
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
) {
  var sortMenuExpanded by remember { mutableStateOf(false) }
  val activeSort = uiState.sortOrderFor(category)
  val categoryItems = remember(uiState.contentState, uiState.categorySortOrders, uiState.usageTimes, category) {
    uiState.itemsForCategory(category)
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
  }

  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = stringResource(category.labelRes),
          onNavigateBack = onNavigateBack,
          onLockClick = onLockVault,
          extraActions = {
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
          state = listState,
          modifier = Modifier
            .widthIn(max = 840.dp)
            .fillMaxSize()
            .testTag("category_items_list"),
          contentPadding = PaddingValues(
            start = horizontalPadding,
            end = horizontalPadding,
            top = 18.dp,
            bottom = 96.dp,
          ),
          verticalArrangement = Arrangement.spacedBy(12.dp),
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
              if (categoryItems.isEmpty()) {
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
              } else {
                itemsIndexed(
                  items = categoryItems,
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
