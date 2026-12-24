package com.aegisvault.app.debug

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.aegisvault.app.R
import com.aegisvault.app.debug.selftest.SecuritySelfTestScreen
import com.aegisvault.app.debug.selftest.SecuritySelfTestViewModel
import com.aegisvault.app.ui.components.DetailRow
import com.aegisvault.app.ui.components.SectionCard

const val ROUTE_DEBUG_SELF_TEST = "debug_security_self_test"

@Composable
fun DebugSettingsSection(onNavigateToSelfTest: () -> Unit) {
  Spacer(modifier = Modifier.height(4.dp))
  Text(
    text = stringResource(R.string.debug_self_test_section),
    style = MaterialTheme.typography.titleMedium,
    color = MaterialTheme.colorScheme.onBackground,
  )
  SectionCard {
    DetailRow(
      icon = Icons.AutoMirrored.Outlined.FactCheck,
      title = stringResource(R.string.debug_self_test_title),
      subtitle = stringResource(R.string.debug_self_test_entry_subtitle),
      onClick = onNavigateToSelfTest,
      testTag = "settings_open_debug_self_test",
    )
  }
}

fun NavGraphBuilder.registerDebugDestinations(
  navController: NavController,
  onLockVault: () -> Unit,
  canRenderProtectedContent: () -> Boolean = { true },
) {
  composable(ROUTE_DEBUG_SELF_TEST) {
    if (!canRenderProtectedContent()) return@composable
    val context = LocalContext.current
    val selfTestViewModel: SecuritySelfTestViewModel = viewModel()
    val uiState by selfTestViewModel.uiState.collectAsStateWithLifecycle()
    SecuritySelfTestScreen(
      uiState = uiState,
      onRunTests = {
        val roots = listOfNotNull(
          context.filesDir,
          context.cacheDir,
          context.noBackupFilesDir,
          context.codeCacheDir,
          context.getDir("shared_prefs", android.content.Context.MODE_PRIVATE),
        )
        // Prefer scanning dataDir root subtrees without touching system-managed directories.
        val dataRoot = context.filesDir.parentFile
        val scanRoots = if (dataRoot != null) listOf(dataRoot) else roots
        selfTestViewModel.runSelfTests(scanRoots)
      },
      onNavigateBack = { navController.popBackStack() },
      onLockVault = onLockVault,
    )
  }
}
