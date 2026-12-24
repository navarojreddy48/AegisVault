package com.aegisvault.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.EyebrowLabel
import com.aegisvault.app.ui.components.OfflineBadge
import com.aegisvault.app.ui.components.SectionCard
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.viewmodel.VaultDashboardUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultDashboardScreen(
  uiState: VaultDashboardUiState,
  onSearchQueryChange: (String) -> Unit,
  onClearSearch: () -> Unit,
  onSelectCategory: (VaultCategory) -> Unit,
  onSetAddSheetOpen: (Boolean) -> Unit,
  onOpenNoteEditor: () -> Unit,
  onOpenItemViewer: () -> Unit,
  onOpenBackupRecovery: () -> Unit,
  onOpenSecuritySettings: () -> Unit,
  onLockVault: () -> Unit,
) {
  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      AegisTopAppBar(
        title = stringResource(R.string.dashboard_title),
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

      Column(
        modifier = Modifier
          .widthIn(max = 840.dp)
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = horizontalPadding, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {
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

        // Honest empty state — zero mock vault items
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
            val categoryLabel = stringResource(uiState.selectedCategory.labelRes)
            val emptyMessage = if (uiState.searchQuery.isBlank()) {
              stringResource(R.string.dashboard_empty_body, categoryLabel)
            } else {
              stringResource(R.string.dashboard_empty_search_body, categoryLabel)
            }
            Text(
              text = emptyMessage,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
            )
          }
        }

        EyebrowLabel(text = stringResource(R.string.dashboard_nav_section))

        if (isWide) {
          Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              SectionCard(modifier = Modifier.weight(1f)) {
                DetailRow(
                  icon = Icons.Outlined.EditNote,
                  title = stringResource(R.string.dashboard_nav_note_editor),
                  subtitle = stringResource(R.string.dashboard_nav_note_editor_sub),
                  onClick = onOpenNoteEditor,
                  testTag = "dashboard_nav_note_editor",
                )
              }
              SectionCard(modifier = Modifier.weight(1f)) {
                DetailRow(
                  icon = Icons.Outlined.Description,
                  title = stringResource(R.string.dashboard_nav_item_viewer),
                  subtitle = stringResource(R.string.dashboard_nav_item_viewer_sub),
                  onClick = onOpenItemViewer,
                  testTag = "dashboard_nav_item_viewer",
                )
              }
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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
          }
        } else {
          SectionCard {
            DetailRow(
              icon = Icons.Outlined.EditNote,
              title = stringResource(R.string.dashboard_nav_note_editor),
              subtitle = stringResource(R.string.dashboard_nav_note_editor_sub),
              showDivider = true,
              onClick = onOpenNoteEditor,
              testTag = "dashboard_nav_note_editor",
            )
            DetailRow(
              icon = Icons.Outlined.Description,
              title = stringResource(R.string.dashboard_nav_item_viewer),
              subtitle = stringResource(R.string.dashboard_nav_item_viewer_sub),
              showDivider = true,
              onClick = onOpenItemViewer,
              testTag = "dashboard_nav_item_viewer",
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
              showDivider = false,
              onClick = onOpenSecuritySettings,
              testTag = "dashboard_nav_settings",
            )
          }
        }

        // Bottom spacing so scrolled content clears the ExtendedFAB comfortably
        Spacer(modifier = Modifier.height(76.dp))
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
              text = stringResource(R.string.add_sheet_subtitle),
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
            icon = Icons.Outlined.EditNote,
            title = stringResource(R.string.dashboard_nav_note_editor),
            subtitle = stringResource(R.string.dashboard_nav_note_editor_sub),
            showDivider = true,
            onClick = {
              onSetAddSheetOpen(false)
              onOpenNoteEditor()
            },
            testTag = "sheet_open_note_editor",
          )
          DetailRow(
            icon = Icons.Outlined.Description,
            title = stringResource(R.string.dashboard_nav_item_viewer),
            subtitle = stringResource(R.string.dashboard_nav_item_viewer_sub),
            showDivider = true,
            onClick = {
              onSetAddSheetOpen(false)
              onOpenItemViewer()
            },
            testTag = "sheet_open_item_viewer",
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
}
