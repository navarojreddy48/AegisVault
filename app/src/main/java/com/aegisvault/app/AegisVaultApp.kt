package com.aegisvault.app

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.aegisvault.app.debug.ROUTE_DEBUG_SELF_TEST
import com.aegisvault.app.debug.registerDebugDestinations
import com.aegisvault.app.navigation.AegisRoute
import com.aegisvault.app.platform.WindowSecurityState
import com.aegisvault.app.ui.screens.BackupRecoveryScreen
import com.aegisvault.app.ui.screens.CreateVaultScreen
import com.aegisvault.app.ui.screens.ItemViewerScreen
import com.aegisvault.app.ui.screens.NoteEditorScreen
import com.aegisvault.app.ui.screens.SecuritySettingsScreen
import com.aegisvault.app.ui.screens.UnlockScreen
import com.aegisvault.app.ui.screens.VaultDashboardScreen
import com.aegisvault.app.ui.screens.WelcomeScreen
import com.aegisvault.app.ui.viewmodel.BackupRecoveryViewModel
import com.aegisvault.app.ui.viewmodel.CreateVaultViewModel
import com.aegisvault.app.ui.viewmodel.ItemViewerViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.SecuritySettingsViewModel
import com.aegisvault.app.ui.viewmodel.UnlockViewModel
import com.aegisvault.app.ui.viewmodel.VaultDashboardViewModel
import com.aegisvault.app.ui.viewmodel.WelcomeViewModel

@Composable
fun AegisVaultApp(windowSecurityState: WindowSecurityState) {
  val navController = rememberNavController()
  val dashboardViewModel: VaultDashboardViewModel = viewModel()
  val securitySettingsViewModel: SecuritySettingsViewModel = viewModel()

  LaunchedEffect(windowSecurityState) {
    securitySettingsViewModel.updateWindowSecurityState(windowSecurityState)
  }

  fun lockVault() {
    dashboardViewModel.resetTransientState()
    navController.navigate(AegisRoute.ROUTE_UNLOCK) {
      popUpTo(AegisRoute.ROUTE_WELCOME) { inclusive = false }
      launchSingleTop = true
    }
  }

  fun openDashboard() {
    navController.navigate(AegisRoute.ROUTE_DASHBOARD) {
      popUpTo(AegisRoute.ROUTE_WELCOME) { inclusive = false }
      launchSingleTop = true
    }
  }

  NavHost(
    navController = navController,
    startDestination = AegisRoute.ROUTE_WELCOME,
    enterTransition = { fadeIn(animationSpec = tween(180)) },
    exitTransition = { fadeOut(animationSpec = tween(140)) },
  ) {
    composable(AegisRoute.ROUTE_WELCOME) {
      val welcomeViewModel: WelcomeViewModel = viewModel()
      welcomeViewModel.uiState.collectAsStateWithLifecycle()
      WelcomeScreen(
        onCreateVaultClick = {
          navController.navigate(AegisRoute.ROUTE_CREATE_VAULT) { launchSingleTop = true }
        },
        onUnlockClick = {
          navController.navigate(AegisRoute.ROUTE_UNLOCK) { launchSingleTop = true }
        },
      )
    }

    composable(AegisRoute.ROUTE_CREATE_VAULT) {
      val createVaultViewModel: CreateVaultViewModel = viewModel()
      createVaultViewModel.uiState.collectAsStateWithLifecycle()
      CreateVaultScreen(
        onNavigateBack = { navController.popBackStack() },
        onGoToUnlock = {
          navController.navigate(AegisRoute.ROUTE_UNLOCK) { launchSingleTop = true }
        },
        onOpenDashboardPlaceholder = { openDashboard() },
      )
    }

    composable(AegisRoute.ROUTE_UNLOCK) {
      val unlockViewModel: UnlockViewModel = viewModel()
      unlockViewModel.uiState.collectAsStateWithLifecycle()
      val canGoBack = navController.previousBackStackEntry != null
      UnlockScreen(
        onNavigateBack = if (canGoBack) {
          { navController.popBackStack() }
        } else {
          null
        },
        onGoToCreateVault = {
          navController.navigate(AegisRoute.ROUTE_CREATE_VAULT) { launchSingleTop = true }
        },
        onOpenDashboardPlaceholder = { openDashboard() },
      )
    }

    composable(AegisRoute.ROUTE_DASHBOARD) {
      val uiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
      VaultDashboardScreen(
        uiState = uiState,
        onSearchQueryChange = dashboardViewModel::updateSearchQuery,
        onClearSearch = dashboardViewModel::clearSearchQuery,
        onSelectCategory = dashboardViewModel::selectCategory,
        onSetAddSheetOpen = dashboardViewModel::setAddSheetOpen,
        onOpenNoteEditor = {
          navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) { launchSingleTop = true }
        },
        onOpenItemViewer = {
          navController.navigate(AegisRoute.ROUTE_ITEM_VIEWER) { launchSingleTop = true }
        },
        onOpenBackupRecovery = {
          navController.navigate(AegisRoute.ROUTE_BACKUP_RECOVERY) { launchSingleTop = true }
        },
        onOpenSecuritySettings = {
          navController.navigate(AegisRoute.ROUTE_SECURITY_SETTINGS) { launchSingleTop = true }
        },
        onLockVault = { lockVault() },
      )
    }

    composable(AegisRoute.ROUTE_ITEM_VIEWER) {
      val itemViewerViewModel: ItemViewerViewModel = viewModel()
      itemViewerViewModel.uiState.collectAsStateWithLifecycle()
      ItemViewerScreen(
        onNavigateBack = { navController.popBackStack() },
        onLockVault = { lockVault() },
      )
    }

    composable(AegisRoute.ROUTE_NOTE_EDITOR) {
      val noteEditorViewModel: NoteEditorViewModel = viewModel()
      noteEditorViewModel.uiState.collectAsStateWithLifecycle()
      NoteEditorScreen(
        onNavigateBack = { navController.popBackStack() },
        onLockVault = { lockVault() },
      )
    }

    composable(AegisRoute.ROUTE_BACKUP_RECOVERY) {
      val backupRecoveryViewModel: BackupRecoveryViewModel = viewModel()
      backupRecoveryViewModel.uiState.collectAsStateWithLifecycle()
      BackupRecoveryScreen(
        onNavigateBack = { navController.popBackStack() },
        onLockVault = { lockVault() },
      )
    }

    composable(AegisRoute.ROUTE_SECURITY_SETTINGS) {
      val uiState by securitySettingsViewModel.uiState.collectAsStateWithLifecycle()
      SecuritySettingsScreen(
        uiState = uiState,
        onNavigateBack = { navController.popBackStack() },
        onOpenBackupRecovery = {
          navController.navigate(AegisRoute.ROUTE_BACKUP_RECOVERY) { launchSingleTop = true }
        },
        onOpenDebugSelfTest = {
          if (ROUTE_DEBUG_SELF_TEST.isNotEmpty()) {
            navController.navigate(ROUTE_DEBUG_SELF_TEST) {
              launchSingleTop = true
            }
          }
        },
        onLockVault = { lockVault() },
      )
    }

    registerDebugDestinations(
      navController = navController,
      onLockVault = { lockVault() },
    )
  }
}
