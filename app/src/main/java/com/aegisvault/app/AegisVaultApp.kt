package com.aegisvault.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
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
import com.aegisvault.app.ui.screens.PassphraseUpdateScreen
import com.aegisvault.app.ui.screens.SecuritySettingsScreen
import com.aegisvault.app.ui.screens.UnlockScreen
import com.aegisvault.app.ui.screens.VaultDashboardScreen
import com.aegisvault.app.ui.screens.WelcomeScreen
import com.aegisvault.app.ui.viewmodel.BackupRecoveryViewModel
import com.aegisvault.app.ui.viewmodel.CreateVaultViewModel
import com.aegisvault.app.ui.viewmodel.ItemViewerViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateViewModel
import com.aegisvault.app.ui.viewmodel.SecuritySettingsViewModel
import com.aegisvault.app.ui.viewmodel.UnlockViewModel
import com.aegisvault.app.ui.viewmodel.VaultDashboardViewModel
import com.aegisvault.app.ui.viewmodel.WelcomeViewModel
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSessionManager

private enum class ExportTarget {
  VIEWER,
  NOTE_EDITOR,
}

@Composable
fun AegisVaultApp(
  windowSecurityState: WindowSecurityState,
  vaultRepository: VaultRepository,
  sessionManager: VaultSessionManager,
) {
  val context = LocalContext.current
  val navController = rememberNavController()
  val dashboardViewModel: VaultDashboardViewModel = viewModel()
  val itemViewerViewModel: ItemViewerViewModel = viewModel()
  val noteEditorViewModel: NoteEditorViewModel = viewModel()
  val securitySettingsViewModel: SecuritySettingsViewModel = viewModel()
  val sessionState by sessionManager.state.collectAsStateWithLifecycle()

  // Held strictly in process memory — never written to saved instance state or nav arguments.
  var selectedViewerItemId by remember { mutableStateOf<String?>(null) }
  var selectedNoteItemId by remember { mutableStateOf<String?>(null) }
  var pendingExportTarget by remember { mutableStateOf<ExportTarget?>(null) }

  val startRoute = remember(vaultRepository) {
    if (vaultRepository.vaultExists()) AegisRoute.ROUTE_UNLOCK else AegisRoute.ROUTE_WELCOME
  }

  // Register before-lock hook so dirty notes are saved encrypted BEFORE session keys are wiped.
  DisposableEffect(sessionManager, vaultRepository, noteEditorViewModel) {
    sessionManager.setBeforeLockHook { session ->
      noteEditorViewModel.saveDirtyNoteSynchronouslyBeforeLock(vaultRepository, session)
    }
    onDispose {
      sessionManager.setBeforeLockHook(null)
    }
  }

  val exportCreateDocLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult(),
  ) { result ->
    // Always cancel the narrow picker exception immediately when the system picker returns.
    sessionManager.endSystemFilePickerException()
    val target = pendingExportTarget
    pendingExportTarget = null
    val uri = result.data?.data
    val session = sessionManager.currentSession()
    if (result.resultCode == Activity.RESULT_OK && uri != null && session != null && target != null) {
      when (target) {
        ExportTarget.VIEWER -> itemViewerViewModel.performExportWrite(
          uri = uri,
          contentResolver = context.contentResolver,
          repository = vaultRepository,
          session = session,
        )
        ExportTarget.NOTE_EDITOR -> noteEditorViewModel.performExportWrite(
          uri = uri,
          contentResolver = context.contentResolver,
          repository = vaultRepository,
          session = session,
        )
      }
    }
  }

  fun launchExportPicker(target: ExportTarget, item: VaultItemMetadata) {
    val session = sessionManager.currentSession() ?: return
    if (!session.isActive) return
    pendingExportTarget = target
    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
      addCategory(Intent.CATEGORY_OPENABLE)
      type = item.mimeType.ifBlank { "application/octet-stream" }
      putExtra(Intent.EXTRA_TITLE, item.name)
    }
    sessionManager.beginSystemFilePickerException()
    try {
      exportCreateDocLauncher.launch(intent)
    } catch (_: ActivityNotFoundException) {
      sessionManager.endSystemFilePickerException()
      pendingExportTarget = null
      when (target) {
        ExportTarget.VIEWER -> itemViewerViewModel.showExportPickerUnavailable()
        ExportTarget.NOTE_EDITOR -> noteEditorViewModel.showExportPickerUnavailable()
      }
    } catch (_: SecurityException) {
      sessionManager.endSystemFilePickerException()
      pendingExportTarget = null
      when (target) {
        ExportTarget.VIEWER -> itemViewerViewModel.showExportPickerUnavailable()
        ExportTarget.NOTE_EDITOR -> noteEditorViewModel.showExportPickerUnavailable()
      }
    }
  }

  LaunchedEffect(windowSecurityState) {
    securitySettingsViewModel.updateWindowSecurityState(windowSecurityState)
  }

  LaunchedEffect(sessionState.autoLockTimeout, sessionState.isUnlocked) {
    securitySettingsViewModel.updateAutoLockTimeout(sessionState.autoLockTimeout)
    securitySettingsViewModel.updateUnlocked(sessionState.isUnlocked)
  }

  // React to any lock trigger (button, background, screen off, inactivity, picker timeout).
  LaunchedEffect(sessionManager) {
    sessionManager.lockEvents.collect {
      dashboardViewModel.resetTransientState()
      itemViewerViewModel.clearAll()
      noteEditorViewModel.clearAll()
      selectedViewerItemId = null
      selectedNoteItemId = null
      pendingExportTarget = null
      navController.navigate(AegisRoute.ROUTE_UNLOCK) {
        popUpTo(navController.graph.id) { inclusive = true }
        launchSingleTop = true
      }
    }
  }

  fun lockVault() {
    // Call sessionManager.lock() FIRST so beforeLockHook can save a dirty note before keys wipe.
    sessionManager.lock()
    dashboardViewModel.resetTransientState()
    itemViewerViewModel.clearAll()
    noteEditorViewModel.clearAll()
    selectedViewerItemId = null
    selectedNoteItemId = null
    pendingExportTarget = null
  }

  fun navigateToDashboard() {
    navController.navigate(AegisRoute.ROUTE_DASHBOARD) {
      popUpTo(navController.graph.id) { inclusive = true }
      launchSingleTop = true
    }
  }

  NavHost(
    navController = navController,
    startDestination = startRoute,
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
      val uiState by createVaultViewModel.uiState.collectAsStateWithLifecycle()
      CreateVaultScreen(
        uiState = uiState,
        onNavigateBack = {
          createVaultViewModel.clearSensitiveState(lockPendingSession = true)
          navController.popBackStack()
        },
        onPassphraseChange = createVaultViewModel::updatePassphrase,
        onConfirmPassphraseChange = createVaultViewModel::updateConfirmPassphrase,
        onToggleShowPassphrase = createVaultViewModel::toggleShowPassphrase,
        onSubmitCreateVault = { createVaultViewModel.createVault(vaultRepository) },
        onGoToUnlock = {
          createVaultViewModel.clearSensitiveState(lockPendingSession = true)
          navController.navigate(AegisRoute.ROUTE_UNLOCK) { launchSingleTop = true }
        },
        onProceedToVerification = createVaultViewModel::proceedToVerification,
        onReturnToRecoveryDisplay = createVaultViewModel::returnToRecoveryDisplay,
        onChallengeInputChange = createVaultViewModel::updateChallengeInput,
        onVerifyRecoveryAndFinish = {
          createVaultViewModel.verifyRecoveryAndFinish(vaultRepository) { session ->
            sessionManager.startSession(session, requireNewPassphrase = false)
            navigateToDashboard()
          }
        },
      )
    }

    composable(AegisRoute.ROUTE_UNLOCK) {
      val unlockViewModel: UnlockViewModel = viewModel()
      val uiState by unlockViewModel.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(vaultRepository) {
        unlockViewModel.syncVaultExists(vaultRepository.vaultExists())
      }
      val canGoBack = navController.previousBackStackEntry != null
      UnlockScreen(
        uiState = uiState,
        onNavigateBack = if (canGoBack) {
          {
            unlockViewModel.clearInput()
            navController.popBackStack()
          }
        } else {
          null
        },
        onInputChange = unlockViewModel::updateInput,
        onToggleShowInput = unlockViewModel::toggleShowInput,
        onSwitchMode = unlockViewModel::switchMode,
        onUnlockClick = {
          unlockViewModel.unlock(vaultRepository) { session, requireNewPassphrase ->
            sessionManager.startSession(session, requireNewPassphrase = requireNewPassphrase)
            if (requireNewPassphrase) {
              navController.navigate(AegisRoute.ROUTE_RECOVERY_NEW_PASSPHRASE) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
              }
            } else {
              navigateToDashboard()
            }
          }
        },
        onGoToCreateVault = {
          unlockViewModel.clearInput()
          navController.navigate(AegisRoute.ROUTE_CREATE_VAULT) { launchSingleTop = true }
        },
      )
    }

    composable(AegisRoute.ROUTE_RECOVERY_NEW_PASSPHRASE) {
      val vm: PassphraseUpdateViewModel = viewModel()
      val uiState by vm.uiState.collectAsStateWithLifecycle()
      PassphraseUpdateScreen(
        isRecoveryReset = true,
        uiState = uiState,
        onNavigateBack = null,
        onLockVault = {
          vm.clear()
          lockVault()
        },
        onCurrentPassphraseChange = vm::updateCurrentPassphrase,
        onNewPassphraseChange = vm::updateNewPassphrase,
        onConfirmPassphraseChange = vm::updateConfirmPassphrase,
        onToggleShowPassphrase = vm::toggleShowPassphrase,
        onSubmit = {
          val session = sessionManager.currentSession()
          if (session == null) {
            lockVault()
          } else {
            vm.saveAfterRecovery(vaultRepository, session) {
              sessionManager.completeRecoveryPassphraseReset()
              navigateToDashboard()
            }
          }
        },
      )
    }

    composable(AegisRoute.ROUTE_CHANGE_PASSPHRASE) {
      val vm: PassphraseUpdateViewModel = viewModel()
      val uiState by vm.uiState.collectAsStateWithLifecycle()
      PassphraseUpdateScreen(
        isRecoveryReset = false,
        uiState = uiState,
        onNavigateBack = {
          vm.clear()
          navController.popBackStack()
        },
        onLockVault = {
          vm.clear()
          lockVault()
        },
        onCurrentPassphraseChange = vm::updateCurrentPassphrase,
        onNewPassphraseChange = vm::updateNewPassphrase,
        onConfirmPassphraseChange = vm::updateConfirmPassphrase,
        onToggleShowPassphrase = vm::toggleShowPassphrase,
        onSubmit = { vm.changePassphrase(vaultRepository) },
      )
    }

    composable(AegisRoute.ROUTE_DASHBOARD) {
      val uiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
      val activeSession = sessionManager.currentSession()

      LaunchedEffect(activeSession) {
        if (activeSession != null) {
          dashboardViewModel.loadItems(vaultRepository, activeSession)
        }
      }

      val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
      ) { uris ->
        // Always cancel the narrow picker exception as soon as the picker returns.
        sessionManager.endSystemFilePickerException()
        val session = sessionManager.currentSession()
        if (uris.isNotEmpty() && session != null) {
          dashboardViewModel.startImport(
            uris = uris,
            contentResolver = context.contentResolver,
            vaultRepository = vaultRepository,
            session = session,
          )
        }
      }

      fun launchImportPicker() {
        val session = sessionManager.currentSession() ?: return
        if (!session.isActive) return
        sessionManager.beginSystemFilePickerException()
        try {
          documentPickerLauncher.launch(VaultConstants.ALLOWED_IMPORT_MIME_TYPES)
        } catch (_: ActivityNotFoundException) {
          sessionManager.endSystemFilePickerException()
          dashboardViewModel.showPickerUnavailableError()
        } catch (_: SecurityException) {
          sessionManager.endSystemFilePickerException()
          dashboardViewModel.showPickerUnavailableError()
        }
      }

      VaultDashboardScreen(
        uiState = uiState,
        onSearchQueryChange = dashboardViewModel::updateSearchQuery,
        onClearSearch = dashboardViewModel::clearSearchQuery,
        onSelectCategory = dashboardViewModel::selectCategory,
        onSelectSortOrder = dashboardViewModel::selectSortOrder,
        onSetAddSheetOpen = dashboardViewModel::setAddSheetOpen,
        onImportFilesClick = { launchImportPicker() },
        onCancelImport = dashboardViewModel::cancelImport,
        onDismissImportSummary = dashboardViewModel::dismissImportSummary,
        onRetryLoad = {
          sessionManager.currentSession()?.let { session ->
            dashboardViewModel.loadItems(vaultRepository, session)
          }
        },
        onDismissBannerError = dashboardViewModel::dismissBannerError,
        onRequestRename = dashboardViewModel::openRenameDialog,
        onRenameInputChange = dashboardViewModel::updateRenameInput,
        onConfirmRename = {
          sessionManager.currentSession()?.let { session ->
            dashboardViewModel.confirmRename(vaultRepository, session)
          }
        },
        onDismissRename = dashboardViewModel::dismissRenameDialog,
        onRequestDelete = dashboardViewModel::openDeleteDialog,
        onConfirmDelete = {
          sessionManager.currentSession()?.let { session ->
            dashboardViewModel.confirmDelete(vaultRepository, session)
          }
        },
        onDismissDelete = dashboardViewModel::dismissDeleteDialog,
        onDamagedItemClick = dashboardViewModel::openDamagedDialog,
        onDismissDamagedDialog = dashboardViewModel::dismissDamagedDialog,
        onNewNoteClick = {
          selectedNoteItemId = null
          noteEditorViewModel.openNewNote()
          navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) { launchSingleTop = true }
        },
        onOpenItem = { item ->
          if (item.metadata.type == VaultItemType.NOTE) {
            selectedNoteItemId = item.id
            navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) { launchSingleTop = true }
          } else {
            selectedViewerItemId = item.id
            navController.navigate(AegisRoute.ROUTE_ITEM_VIEWER) { launchSingleTop = true }
          }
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
      val uiState by itemViewerViewModel.uiState.collectAsStateWithLifecycle()
      val activeSession = sessionManager.currentSession()
      val targetId = selectedViewerItemId

      LaunchedEffect(activeSession, targetId) {
        if (activeSession != null && targetId != null) {
          itemViewerViewModel.loadItem(vaultRepository, activeSession, targetId)
        }
      }

      // Close PdfRenderer, ParcelFileDescriptor, and decoded bitmaps as soon as viewer is left.
      DisposableEffect(Unit) {
        onDispose {
          itemViewerViewModel.clearAll()
        }
      }

      ItemViewerScreen(
        uiState = uiState,
        onNavigateBack = {
          itemViewerViewModel.clearAll()
          selectedViewerItemId = null
          navController.popBackStack()
        },
        onLockVault = { lockVault() },
        onSelectPdfPage = itemViewerViewModel::goToPdfPage,
        onEditNoteClick = {
          val noteId = uiState.item?.objectFileName() ?: return@ItemViewerScreen
          itemViewerViewModel.clearAll()
          selectedViewerItemId = null
          selectedNoteItemId = noteId
          navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) {
            popUpTo(AegisRoute.ROUTE_ITEM_VIEWER) { inclusive = true }
            launchSingleTop = true
          }
        },
        onRequestExport = itemViewerViewModel::requestExport,
        onContinueExportWarning = itemViewerViewModel::proceedToExportReauth,
        onExportPassphraseChange = itemViewerViewModel::updateExportPassphrase,
        onToggleExportPassphraseVisibility = itemViewerViewModel::toggleExportPassphraseVisibility,
        onSubmitExportReauth = {
          itemViewerViewModel.verifyPassphraseForExport(vaultRepository) { item ->
            launchExportPicker(ExportTarget.VIEWER, item)
          }
        },
        onDismissExportDialog = itemViewerViewModel::dismissExportDialog,
        onDismissExportStatus = itemViewerViewModel::dismissExportStatusMessage,
      )
    }

    composable(AegisRoute.ROUTE_NOTE_EDITOR) {
      val uiState by noteEditorViewModel.uiState.collectAsStateWithLifecycle()
      val activeSession = sessionManager.currentSession()
      val noteId = selectedNoteItemId

      LaunchedEffect(activeSession, noteId) {
        if (activeSession == null) return@LaunchedEffect
        if (noteId != null) {
          noteEditorViewModel.loadExistingNote(vaultRepository, activeSession, noteId)
        } else {
          noteEditorViewModel.openNewNote()
        }
      }

      fun leaveNoteEditor() {
        noteEditorViewModel.clearAll()
        selectedNoteItemId = null
        sessionManager.currentSession()?.let { session ->
          dashboardViewModel.loadItems(vaultRepository, session)
        }
        navController.popBackStack()
      }

      NoteEditorScreen(
        uiState = uiState,
        onTitleChange = noteEditorViewModel::updateTitle,
        onBodyChange = noteEditorViewModel::updateBody,
        onSaveClick = {
          val session = sessionManager.currentSession() ?: return@NoteEditorScreen
          noteEditorViewModel.saveNote(vaultRepository, session) {
            sessionManager.currentSession()?.let { active ->
              dashboardViewModel.loadItems(vaultRepository, active)
            }
          }
        },
        onBackClick = {
          noteEditorViewModel.requestBack { leaveNoteEditor() }
        },
        onSaveAndLeave = {
          val session = sessionManager.currentSession() ?: return@NoteEditorScreen
          noteEditorViewModel.saveNote(vaultRepository, session) {
            leaveNoteEditor()
          }
        },
        onDiscardAndLeave = {
          noteEditorViewModel.discardAndLeave { leaveNoteEditor() }
        },
        onDismissUnsavedDialog = noteEditorViewModel::dismissUnsavedDialog,
        onLockVault = { lockVault() },
        onRequestExport = noteEditorViewModel::requestExport,
        onContinueExportWarning = noteEditorViewModel::proceedToExportReauth,
        onExportPassphraseChange = noteEditorViewModel::updateExportPassphrase,
        onToggleExportPassphraseVisibility = noteEditorViewModel::toggleExportPassphraseVisibility,
        onSubmitExportReauth = {
          noteEditorViewModel.verifyPassphraseForExport(vaultRepository) { item ->
            launchExportPicker(ExportTarget.NOTE_EDITOR, item)
          }
        },
        onDismissExportDialog = noteEditorViewModel::dismissExportDialog,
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
        onSelectAutoLockTimeout = sessionManager::setAutoLockTimeout,
        onOpenChangePassphrase = {
          navController.navigate(AegisRoute.ROUTE_CHANGE_PASSPHRASE) { launchSingleTop = true }
        },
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
