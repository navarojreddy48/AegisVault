package com.aegisvault.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aegisvault.app.R
import com.aegisvault.app.ui.components.AegisBackground
import com.aegisvault.app.ui.components.AegisTopAppBar
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.SectionCard

@Composable
fun AddVaultChoiceScreen(
  onNavigateBack: () -> Unit,
  onCreateNewVault: () -> Unit,
  onRestoreFromBackup: () -> Unit,
) {
  AegisBackground {
    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      topBar = {
        AegisTopAppBar(
          title = stringResource(R.string.add_vault_choice_title),
          onNavigateBack = onNavigateBack,
        )
      },
    ) { innerPadding ->
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          modifier = Modifier
            .widthIn(max = 560.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
          verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              text = stringResource(R.string.add_vault_choice_headline),
              style = MaterialTheme.typography.headlineSmall,
              color = MaterialTheme.colorScheme.onBackground,
              modifier = Modifier.testTag("add_vault_choice_headline"),
            )
            Text(
              text = stringResource(R.string.create_vault_add_missing_hint),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          SectionCard(modifier = Modifier.fillMaxWidth()) {
            DetailRow(
              icon = Icons.Outlined.Add,
              title = stringResource(R.string.add_vault_choice_create),
              subtitle = stringResource(R.string.add_vault_choice_create_sub),
              showDivider = true,
              onClick = onCreateNewVault,
              testTag = "add_vault_choice_create",
            )
            DetailRow(
              icon = Icons.Outlined.FileOpen,
              title = stringResource(R.string.add_vault_choice_restore),
              subtitle = stringResource(R.string.add_vault_choice_restore_sub),
              showDivider = false,
              onClick = onRestoreFromBackup,
              testTag = "add_vault_choice_restore",
            )
          }

          Text(
            text = stringResource(R.string.vault_stay_separate_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}
