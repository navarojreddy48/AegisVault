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
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.TextSnippet
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DamagedItemDialog
import com.aegisvault.app.ui.components.DeleteItemDialog
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.GlassButton
import com.aegisvault.app.ui.components.GlassCard
import com.aegisvault.app.ui.components.GlassChip
import com.aegisvault.app.ui.components.GlassDialogSurfaceModifier
import com.aegisvault.app.ui.components.GlassIconTile
import com.aegisvault.app.ui.components.GlassTextField
import com.aegisvault.app.ui.components.ImportBatchDialog
import com.aegisvault.app.ui.components.OfflineBadge
import com.aegisvault.app.ui.components.RenameItemDialog
import com.aegisvault.app.ui.components.SectionCard
import com.aegisvault.app.ui.components.aegisGlassBorderStroke
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.theme.AegisButtonShape
import com.aegisvault.app.ui.theme.AegisCardShape
import com.aegisvault.app.ui.theme.AegisDialogSurface
import com.aegisvault.app.ui.theme.AegisGlassFillMid
import com.aegisvault.app.ui.theme.AegisTypeDocument
import com.aegisvault.app.ui.theme.AegisTypeImage
import com.aegisvault.app.ui.theme.AegisTypeNote
import com.aegisvault.app.ui.theme.AegisTypeOther
import com.aegisvault.app.ui.theme.AegisTypePdf
import com.aegisvault.app.ui.theme.AegisTypeText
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

  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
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
          shape = AegisButtonShape,
          containerColor = MaterialTheme.colorScheme.primary,
          contentColor = MaterialTheme.colorScheme.onPrimary,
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
            top = 18.dp,
            bottom = 104.dp,
          ),
          verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
          // 1. Vault card with shield + real vault name + real protection type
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

          // 2. Small line with real item count & total size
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

          // 3. Search field, category chips & sort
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

          item(key = "filters_and_sort") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                VaultCategory.entries.forEach { category ->
                  GlassChip(
                    selected = uiState.selectedCategory == category,
                    label = stringResource(category.labelRes),
                    onClick = { onSelectCategory(category) },
                    modifier = Modifier.testTag("category_chip_${category.name.lowercase()}"),
                  )
                }
              }

              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                VaultSortOrder.entries.forEach { order ->
                  GlassChip(
                    selected = uiState.sortOrder == order,
                    label = stringResource(order.labelRes),
                    onClick = { onSelectSortOrder(order) },
                    modifier = Modifier.testTag("sort_chip_${order.name.lowercase()}"),
                  )
                }
              }
            }
          }

          // 4. File list as glass rows with coloured type icons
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
                    GlassIconTile(
                      icon = Icons.Outlined.FolderOpen,
                      tint = MaterialTheme.colorScheme.primary,
                      size = 56.dp,
                      iconSize = 26.dp,
                    )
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

          // 5. Primary "Import & encrypt" button
          item(key = "primary_import_encrypt") {
            GlassButton(
              text = stringResource(R.string.dashboard_action_import_encrypt),
              onClick = onImportFilesClick,
              isPrimary = true,
              leadingIcon = Icons.Outlined.UploadFile,
              minHeight = 56.dp,
              modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
              testTag = "dashboard_empty_import_button",
            )
          }

          item(key = "tools_header") {
            Spacer(modifier = Modifier.height(6.dp))
            EyebrowLabel(text = stringResource(R.string.dashboard_nav_section))
          }

          item(key = "tools_cards") {
            if (isWide) {
              Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                  SectionCard(modifier = Modifier.weight(1f)) {
                    DetailRow(
                      icon = Icons.Outlined.EditNote,
                      iconTint = AegisTypeNote,
                      title = stringResource(R.string.dashboard_nav_note_editor),
                      subtitle = stringResource(R.string.dashboard_nav_note_editor_sub),
                      onClick = onNewNoteClick,
                      testTag = "dashboard_nav_note_editor",
                    )
                  }
                  SectionCard(modifier = Modifier.weight(1f)) {
                    DetailRow(
                      icon = Icons.Outlined.Backup,
                      iconTint = AegisTypeImage,
                      title = stringResource(R.string.dashboard_nav_backup),
                      subtitle = stringResource(R.string.dashboard_nav_backup_sub),
                      onClick = onOpenBackupRecovery,
                      testTag = "dashboard_nav_backup",
                    )
                  }
                  SectionCard(modifier = Modifier.weight(1f)) {
                    DetailRow(
                      icon = Icons.Outlined.Security,
                      iconTint = AegisTypeText,
                      title = stringResource(R.string.dashboard_nav_settings),
                      subtitle = stringResource(R.string.dashboard_nav_settings_sub),
                      onClick = onOpenSecuritySettings,
                      testTag = "dashboard_nav_settings",
                    )
                  }
                }
                if (showSwitchVault || showAddAnotherVault) {
                  SectionCard {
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
            } else {
              SectionCard {
                DetailRow(
                  icon = Icons.Outlined.EditNote,
                  iconTint = AegisTypeNote,
                  title = stringResource(R.string.dashboard_nav_note_editor),
                  subtitle = stringResource(R.string.dashboard_nav_note_editor_sub),
                  showDivider = true,
                  onClick = onNewNoteClick,
                  testTag = "dashboard_nav_note_editor",
                )
                DetailRow(
                  icon = Icons.Outlined.Backup,
                  iconTint = AegisTypeImage,
                  title = stringResource(R.string.dashboard_nav_backup),
                  subtitle = stringResource(R.string.dashboard_nav_backup_sub),
                  showDivider = true,
                  onClick = onOpenBackupRecovery,
                  testTag = "dashboard_nav_backup",
                )
                DetailRow(
                  icon = Icons.Outlined.Security,
                  iconTint = AegisTypeText,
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
  }

  if (uiState.isAddSheetOpen) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { onSetAddSheetOpen(false) },
      sheetState = sheetState,
      containerColor = AegisDialogSurface,
      contentColor = MaterialTheme.colorScheme.onSurface,
      shape = AegisCardShape,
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
            iconTint = AegisTypeNote,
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
            iconTint = AegisTypeImage,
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
    item.metadata.mimeType == "application/pdf" -> Icons.Outlined.PictureAsPdf
    item.metadata.mimeType == "text/plain" -> Icons.Outlined.TextSnippet
    item.metadata.type == VaultItemType.IMAGE -> Icons.Outlined.Image
    item.metadata.type == VaultItemType.NOTE -> Icons.Outlined.EditNote
    else -> Icons.Outlined.Description
  }
  val iconTint = when {
    item.isDamaged -> MaterialTheme.colorScheme.error
    item.metadata.mimeType == "application/pdf" -> AegisTypePdf
    item.metadata.mimeType == "text/plain" -> AegisTypeText
    item.metadata.type == VaultItemType.IMAGE -> AegisTypeImage
    item.metadata.type == VaultItemType.NOTE -> AegisTypeNote
    item.metadata.type == VaultItemType.DOCUMENT -> AegisTypeDocument
    else -> AegisTypeOther
  }

  Surface(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("vault_item_card_${item.id}")
      .clickable(onClick = onClick),
    shape = AegisCardShape,
    color = AegisGlassFillMid,
    border = if (item.isDamaged) {
      BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f))
    } else {
      aegisGlassBorderStroke()
    },
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 68.dp)
        .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      GlassIconTile(
        icon = icon,
        tint = iconTint,
        size = 44.dp,
        iconSize = 22.dp,
      )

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
          containerColor = AegisDialogSurface,
          modifier = GlassDialogSurfaceModifier(MaterialTheme.shapes.medium),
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
