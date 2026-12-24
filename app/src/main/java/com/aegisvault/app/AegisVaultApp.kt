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
import androidx.navigation.compose.currentBackStackEntryAsState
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
import com.aegisvault.app.ui.screens.RestoreVaultScreen
import com.aegisvault.app.ui.screens.SecuritySettingsScreen
import com.aegisvault.app.ui.screens.UnlockScreen
import com.aegisvault.app.ui.screens.VaultDashboardScreen
import com.aegisvault.app.ui.screens.WelcomeScreen
import com.aegisvault.app.ui.viewmodel.BackupRecoveryViewModel
import com.aegisvault.app.ui.viewmodel.CreateVaultViewModel
import com.aegisvault.app.ui.viewmodel.ItemViewerViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateViewModel
import com.aegisvault.app.ui.viewmodel.RestoreVaultViewModel
import com.aegisvault.app.ui.viewmodel.SecuritySettingsViewModel
import com.aegisvault.app.ui.viewmodel.UnlockViewModel
import com.aegisvault.app.ui.viewmodel.VaultDashboardViewModel
import com.aegisvault.app.ui.viewmodel.WelcomeViewModel
import com.aegisvault.app.vault.SystemPickerKind
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AegisVaultApp(
  windowSecurityState: WindowSecurityState,
  sessionHolder: VaultSessionHolder,
) {
  val context = LocalContext.current
  val appScope = rememberCoroutineScope()
  val navController = rememberNavController()
  val vaultRepository = sessionHolder.vaultRepository
  val sessionManager = sessionHolder.sessionManager
  val dashboardViewModel: VaultDashboardViewModel = viewModel()
  val itemViewerViewModel: ItemViewerViewModel = viewModel()
  val noteEditorViewModel: NoteEditorViewModel = viewModel()
  val backupRecoveryViewModel: BackupRecoveryViewModel = viewModel()
  val securitySettingsViewModel: SecuritySettingsViewModel = viewModel()
  val sessionState by sessionManager.state.collectAsStateWithLifecycle()

  // Held strictly in process memory (retained in sessionHolder across config changes).
  // Never written to saved instance state or nav arguments.
  var selectedViewerItemId by remember(sessionHolder) { mutableStateOf(sessionHolder.selectedViewerItemId) }
  var selectedNoteItemId by remember(sessionHolder) { mutableStateOf(sessionHolder.selectedNoteItemId) }
  var activeNoteSessionId by remember(sessionHolder) { mutableStateOf(sessionHolder.activeNoteEditingSessionId) }

  fun setViewerItemId(id: String?) {
    sessionHolder.selectedViewerItemId = id
    selectedViewerItemId = id
  }

  fun setNoteItemId(id: String?) {
    sessionHolder.selectedNoteItemId = id
    selectedNoteItemId = id
  }

  fun beginNoteSession(existingObjectId: String?) {
    val sid = sessionHolder.beginNoteEditingSession(existingObjectId)
    selectedNoteItemId = existingObjectId
    activeNoteSessionId = sid
  }

  fun clearNoteSession() {
    sessionHolder.clearNoteEditingSession()
    selectedNoteItemId = null
    activeNoteSessionId = null
  }

  fun clearDecryptedState() {
    securitySettingsViewModel.clearSecrets()
    backupRecoveryViewModel.clearOnLock()
    dashboardViewModel.resetTransientState()
    itemViewerViewModel.clearAll()
    noteEditorViewModel.clearAll()
    sessionHolder.clearInMemorySelection()
    setViewerItemId(null)
    clearNoteSession()
  }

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
    val target = sessionHolder.pendingExportTarget
    sessionHolder.pendingExportTarget = null
    val uri = result.data?.data
    val session = sessionManager.currentSession()
    if (result.resultCode == Activity.RESULT_OK && uri != null) {
      if (session == null || !session.isActive || target == null) {
        sessionManager.markExportLockedWhilePickerOpen()
        appScope.launch {
          val deleted = withContext(Dispatchers.IO) {
            runCatching {
              android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
            }.getOrDefault(false)
          }
          when (target) {
            ExportTarget.VIEWER -> itemViewerViewModel.showExportLostMessage(deleted)
            ExportTarget.NOTE_EDITOR -> noteEditorViewModel.showExportLostMessage(deleted)
            null -> {
              itemViewerViewModel.showExportLostMessage(deleted)
              noteEditorViewModel.showExportLostMessage(deleted)
            }
          }
        }
        return@rememberLauncherForActivityResult
      }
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
    } else if (target == ExportTarget.NOTE_EDITOR) {
      noteEditorViewModel.onExportPickerCancelled()
    }
  }

  fun launchExportPicker(target: ExportTarget, item: VaultItemMetadata) {
    val session = sessionManager.currentSession() ?: return
    if (!session.isActive) return
    sessionHolder.pendingExportTarget = target
    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
      addCategory(Intent.CATEGORY_OPENABLE)
      type = item.mimeType.ifBlank { "application/octet-stream" }
      putExtra(Intent.EXTRA_TITLE, item.name)
    }
    sessionManager.beginSystemFilePickerException(SystemPickerKind.EXPORT)
    try {
      exportCreateDocLauncher.launch(intent)
    } catch (_: ActivityNotFoundException) {
      sessionManager.endSystemFilePickerException()
      sessionHolder.pendingExportTarget = null
      when (target) {
        ExportTarget.VIEWER -> itemViewerViewModel.showExportPickerUnavailable()
        ExportTarget.NOTE_EDITOR -> noteEditorViewModel.showExportPickerUnavailable()
      }
    } catch (_: SecurityException) {
      sessionManager.endSystemFilePickerException()
      sessionHolder.pendingExportTarget = null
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

  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = navBackStackEntry?.destination?.route

  // Session-state navigation guard: even after process death route restoration, never stay on
  // a protected destination without a live active session.
  LaunchedEffect(sessionState.isUnlocked, currentRoute) {
    if (AegisRoute.isProtectedRoute(currentRoute) &&
      (!sessionState.isUnlocked || sessionManager.currentSession() == null)
    ) {
      clearDecryptedState()
      navController.navigate(AegisRoute.ROUTE_UNLOCK) {
        popUpTo(navController.graph.id) { inclusive = true }
        launchSingleTop = true
      }
    }
  }

  // Clear typed passphrases and recovery codes on background / screen-off even when already locked.
  LaunchedEffect(sessionManager) {
    sessionManager.backgroundEvents.collect {
      itemViewerViewModel.clearExportPassphraseInput()
      noteEditorViewModel.clearExportPassphraseInput()
      backupRecoveryViewModel.clearTypedSecrets()
      securitySettingsViewModel.clearSecrets()
    }
  }

  // React to any lock trigger (button, background, screen off, inactivity, picker timeout).
  LaunchedEffect(sessionManager) {
    sessionManager.lockEvents.collect {
      clearDecryptedState()
      navController.navigate(AegisRoute.ROUTE_UNLOCK) {
        popUpTo(navController.graph.id) { inclusive = true }
        launchSingleTop = true
      }
    }
  }

  fun lockVault(isManual: Boolean = true) {
    backupRecoveryViewModel.cancelBackup()
    securitySettingsViewModel.cancelActivePrompt()
    // Call sessionManager.lock() FIRST so beforeLockHook can save a dirty note before keys wipe.
    sessionManager.lock(isManual = isManual)
    clearDecryptedState()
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
      val welcomeUiState by welcomeViewModel.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(vaultRepository) {
        welcomeViewModel.syncUnfinishedSetup(vaultRepository)
      }
      WelcomeScreen(
        hasUnfinishedSetup = welcomeUiState.hasUnfinishedSetup,
        showRemoveUnfinishedDialog = welcomeUiState.showRemoveUnfinishedDialog,
        removeUnfinishedError = welcomeUiState.removeUnfinishedError,
        onRequestRemoveUnfinishedSetup = welcomeViewModel::requestRemoveUnfinishedSetup,
        onDismissRemoveUnfinishedSetup = welcomeViewModel::dismissRemoveUnfinishedSetup,
        onConfirmRemoveUnfinishedSetup = { welcomeViewModel.confirmRemoveUnfinishedSetup(vaultRepository) },
        onCreateVaultClick = {
          navController.navigate(AegisRoute.ROUTE_CREATE_VAULT) { launchSingleTop = true }
        },
        onUnlockClick = {
          navController.navigate(AegisRoute.ROUTE_UNLOCK) { launchSingleTop = true }
        },
        onRestoreBackupClick = {
          navController.navigate(AegisRoute.ROUTE_RESTORE_VAULT) { launchSingleTop = true }
        },
      )
    }

    composable(AegisRoute.ROUTE_RESTORE_VAULT) {
      val restoreVm: RestoreVaultViewModel = viewModel()
      val uiState by restoreVm.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(vaultRepository) {
        restoreVm.syncVaultExists(
          exists = vaultRepository.vaultExists(),
          unfinishedSetup = vaultRepository.hasUnfinishedSetupArtifacts(),
        )
      }
      LaunchedEffect(sessionManager) {
        sessionManager.backgroundEvents.collect {
          restoreVm.clearSensitiveInputs()
        }
      }
      val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
      ) { uri ->
        if (uri != null) {
          restoreVm.onBackupFileSelected(uri)
        }
      }
      RestoreVaultScreen(
        uiState = uiState,
        onNavigateBack = {
          restoreVm.clearAll()
          navController.popBackStack()
        },
        onPickBackupFile = {
          try {
            openBackupLauncher.launch(arrayOf("*/*"))
          } catch (_: ActivityNotFoundException) {
            restoreVm.onPickerUnavailable()
          } catch (_: SecurityException) {
            restoreVm.onPickerUnavailable()
          }
        },
        onRecoveryCodeChange = restoreVm::updateRecoveryCodeInput,
        onToggleShowRecoveryCode = restoreVm::toggleShowRecoveryCode,
        onInspectBackup = { restoreVm.inspectBackup(context.contentResolver, vaultRepository) },
        onProceedToPassphrase = restoreVm::proceedToSetPassphrase,
        onBackToStep = restoreVm::backToStep,
        onNewPassphraseChange = restoreVm::updateNewPassphrase,
        onConfirmPassphraseChange = restoreVm::updateConfirmPassphrase,
        onToggleShowPassphrase = restoreVm::toggleShowPassphrase,
        onStartRestore = {
          restoreVm.startRestore(
            contentResolver = context.contentResolver,
            repository = vaultRepository,
            onRestoreRunningChanged = sessionHolder::setRestoreInProgress,
          )
        },
        onConfirmFortressDowngrade = {
          restoreVm.confirmDowngradeAndRestore(
            contentResolver = context.contentResolver,
            repository = vaultRepository,
            onRestoreRunningChanged = sessionHolder::setRestoreInProgress,
          )
        },
        onRetryFortressRestore = {
          restoreVm.retryFortressRestore(
            contentResolver = context.contentResolver,
            repository = vaultRepository,
            onRestoreRunningChanged = sessionHolder::setRestoreInProgress,
          )
        },
        onDismissFortressDowngrade = restoreVm::dismissFortressDowngradeDialog,
        onGoToUnlock = {
          restoreVm.clearAll()
          navController.navigate(AegisRoute.ROUTE_UNLOCK) {
            popUpTo(navController.graph.id) { inclusive = true }
            launchSingleTop = true
          }
        },
      )
    }

    composable(AegisRoute.ROUTE_CREATE_VAULT) {
      val createVaultViewModel: CreateVaultViewModel = viewModel()
      val uiState by createVaultViewModel.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(sessionManager) {
        sessionManager.backgroundEvents.collect {
          createVaultViewModel.onAppBackgrounded()
        }
      }
      LaunchedEffect(sessionManager) {
        sessionManager.creationInterruptedEvents.collect {
          createVaultViewModel.onSetupInterrupted()
        }
      }
      LaunchedEffect(uiState.errorType) {
        if (uiState.errorType == com.aegisvault.app.ui.viewmodel.CreateVaultError.CREATED_LOCKED_AFTER_BACKGROUND &&
          vaultRepository.vaultExists()
        ) {
          createVaultViewModel.clearSensitiveState(lockPendingSession = true)
          navController.navigate(AegisRoute.ROUTE_UNLOCK) {
            popUpTo(navController.graph.id) { inclusive = true }
            launchSingleTop = true
          }
        }
      }
      CreateVaultScreen(
        uiState = uiState,
        onNavigateBack = {
          if (!uiState.isCommitting) {
            createVaultViewModel.clearSensitiveState(lockPendingSession = true)
            if (vaultRepository.vaultExists()) {
              navController.navigate(AegisRoute.ROUTE_UNLOCK) {
                popUpTo(navController.graph.id) { inclusive = true }
                launchSingleTop = true
              }
            } else {
              navController.popBackStack()
            }
          }
        },
        onSelectMode = createVaultViewModel::selectSecurityMode,
        onUseStandardMode = createVaultViewModel::switchToStandardMode,
        onPassphraseChange = createVaultViewModel::updatePassphrase,
        onConfirmPassphraseChange = createVaultViewModel::updateConfirmPassphrase,
        onToggleShowPassphrase = createVaultViewModel::toggleShowPassphrase,
        onSubmitCreateVault = { createVaultViewModel.createVault(vaultRepository, sessionManager) },
        onGoToUnlock = {
          createVaultViewModel.clearSensitiveState(lockPendingSession = true)
          navController.navigate(AegisRoute.ROUTE_UNLOCK) {
            popUpTo(navController.graph.id) { inclusive = true }
            launchSingleTop = true
          }
        },
        onProceedToVerification = createVaultViewModel::proceedToVerification,
        onReturnToRecoveryDisplay = createVaultViewModel::returnToRecoveryDisplay,
        onChallengeInputChange = createVaultViewModel::updateChallengeInput,
        onVerifyRecoveryAndFinish = {
          createVaultViewModel.verifyRecoveryAndFinish(vaultRepository, sessionManager) {
            navigateToDashboard()
          }
        },
      )
    }

    composable(AegisRoute.ROUTE_UNLOCK) {
      val unlockViewModel: UnlockViewModel = viewModel()
      val uiState by unlockViewModel.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(sessionState.exportLockedWhilePickerOpen) {
        if (sessionState.exportLockedWhilePickerOpen) {
          sessionManager.consumeExportLockedNotice()
          unlockViewModel.showExportLockedNotice()
        }
      }
      LaunchedEffect(vaultRepository, context) {
        unlockViewModel.syncBiometricAvailability(context, vaultRepository)
        val wasManualLock = sessionManager.consumeLastLockWasManual()
        if (unlockViewModel.shouldAutoPromptBiometric(wasManualLock)) {
          unlockViewModel.startBiometricUnlock(context, vaultRepository, sessionManager) {
            navigateToDashboard()
          }
        }
      }
      LaunchedEffect(sessionManager) {
        sessionManager.backgroundEvents.collect {
          unlockViewModel.clearInput()
        }
      }
      DisposableEffect(Unit) {
        onDispose {
          unlockViewModel.cancelBiometricPrompt()
        }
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
          unlockViewModel.unlock(vaultRepository, sessionManager) { _, requireNewPassphrase ->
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
        onFingerprintUnlockClick = {
          unlockViewModel.startBiometricUnlock(context, vaultRepository, sessionManager) {
            navigateToDashboard()
          }
        },
        onDismissExportLockedNotice = unlockViewModel::dismissExportLockedNotice,
        onGoToCreateVault = {
          unlockViewModel.clearInput()
          navController.navigate(AegisRoute.ROUTE_CREATE_VAULT) { launchSingleTop = true }
        },
      )
    }

    composable(AegisRoute.ROUTE_RECOVERY_NEW_PASSPHRASE) {
      val activeSession = sessionManager.currentSession()
      if (!sessionState.isUnlocked || activeSession == null) return@composable
      val vm: PassphraseUpdateViewModel = viewModel()
      val uiState by vm.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(sessionManager) {
        sessionManager.backgroundEvents.collect { vm.clear() }
      }
      PassphraseUpdateScreen(
        isRecoveryReset = true,
        uiState = uiState,
        onNavigateBack = null,
        onLockVault = {
          vm.clear()
          lockVault()
        },
        onCurrentPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          vm.updateCurrentPassphrase(value)
        },
        onNewPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          vm.updateNewPassphrase(value)
        },
        onConfirmPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          vm.updateConfirmPassphrase(value)
        },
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
        onContinueWithoutNewPassphrase = {
          vm.continueWithoutNewPassphrase(sessionManager) {
            navigateToDashboard()
          }
        },
      )
    }

    composable(AegisRoute.ROUTE_CHANGE_PASSPHRASE) {
      val activeSession = sessionManager.currentSession()
      if (!sessionState.isUnlocked || activeSession == null) return@composable
      val vm: PassphraseUpdateViewModel = viewModel()
      val uiState by vm.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(sessionManager) {
        sessionManager.backgroundEvents.collect { vm.clear() }
      }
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
        onCurrentPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          vm.updateCurrentPassphrase(value)
        },
        onNewPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          vm.updateNewPassphrase(value)
        },
        onConfirmPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          vm.updateConfirmPassphrase(value)
        },
        onToggleShowPassphrase = vm::toggleShowPassphrase,
        onSubmit = { vm.changePassphrase(vaultRepository) },
      )
    }

    composable(AegisRoute.ROUTE_DASHBOARD) {
      val activeSession = sessionManager.currentSession()
      if (!sessionState.isUnlocked || activeSession == null) return@composable
      val uiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()

      LaunchedEffect(activeSession) {
        dashboardViewModel.loadItems(vaultRepository, activeSession)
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
        sessionManager.beginSystemFilePickerException(SystemPickerKind.IMPORT)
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
        importLockedNotice = sessionState.importLockedWhilePickerOpen,
        onDismissImportLockedNotice = sessionManager::consumeImportLockedNotice,
        recoveryWithoutPassphraseNotice = sessionState.recoveryWithoutPassphraseNotice,
        onSearchQueryChange = { value ->
          sessionManager.recordUserInteraction()
          dashboardViewModel.updateSearchQuery(value)
        },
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
        onRenameInputChange = { value ->
          sessionManager.recordUserInteraction()
          dashboardViewModel.updateRenameInput(value)
        },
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
          beginNoteSession(null)
          navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) { launchSingleTop = true }
        },
        onOpenItem = { item ->
          if (item.metadata.type == VaultItemType.NOTE) {
            beginNoteSession(item.id)
            navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) { launchSingleTop = true }
          } else {
            setViewerItemId(item.id)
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
      val activeSession = sessionManager.currentSession()
      if (!sessionState.isUnlocked || activeSession == null) return@composable
      val uiState by itemViewerViewModel.uiState.collectAsStateWithLifecycle()
      val targetId = selectedViewerItemId

      LaunchedEffect(activeSession, targetId) {
        if (targetId != null) {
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
          setViewerItemId(null)
          navController.popBackStack()
        },
        onLockVault = { lockVault() },
        onSelectPdfPage = itemViewerViewModel::goToPdfPage,
        onEditNoteClick = {
          val noteId = uiState.item?.objectFileName() ?: return@ItemViewerScreen
          itemViewerViewModel.clearAll()
          setViewerItemId(null)
          beginNoteSession(noteId)
          navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) {
            popUpTo(AegisRoute.ROUTE_ITEM_VIEWER) { inclusive = true }
            launchSingleTop = true
          }
        },
        onRequestExport = itemViewerViewModel::requestExport,
        onContinueExportWarning = itemViewerViewModel::proceedToExportReauth,
        onExportPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          itemViewerViewModel.updateExportPassphrase(value)
        },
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
      val activeSession = sessionManager.currentSession()
      if (!sessionState.isUnlocked || activeSession == null) return@composable
      val uiState by noteEditorViewModel.uiState.collectAsStateWithLifecycle()
      val noteId = selectedNoteItemId
      val editingSessionId = activeNoteSessionId ?: remember(sessionHolder) {
        sessionHolder.beginNoteEditingSession(noteId).also { activeNoteSessionId = it }
      }

      DisposableEffect(noteEditorViewModel, sessionHolder) {
        noteEditorViewModel.onObjectIdCommitted = { committedId ->
          setNoteItemId(committedId)
        }
        onDispose {
          noteEditorViewModel.onObjectIdCommitted = null
        }
      }

      LaunchedEffect(sessionHolder.appPreferences) {
        noteEditorViewModel.setAutosaveEnabled(sessionHolder.appPreferences.isNoteAutosaveEnabled())
      }

      LaunchedEffect(activeSession, editingSessionId) {
        if (noteId != null) {
          noteEditorViewModel.loadExistingNote(
            repository = vaultRepository,
            session = activeSession,
            objectIdHex = noteId,
            editingSessionId = editingSessionId,
          )
        } else {
          noteEditorViewModel.openNewNote(editingSessionId = editingSessionId)
        }
      }

      val leftEditorOnce = remember(editingSessionId) { AtomicBoolean(false) }

      fun leaveNoteEditor() {
        if (!leftEditorOnce.compareAndSet(false, true)) return
        noteEditorViewModel.clearAll()
        clearNoteSession()
        sessionManager.currentSession()?.let { session ->
          dashboardViewModel.loadItems(vaultRepository, session)
        }
        if (navController.currentDestination?.route == AegisRoute.ROUTE_NOTE_EDITOR) {
          navController.popBackStack()
        }
      }

      NoteEditorScreen(
        uiState = uiState,
        onTitleChange = { value ->
          sessionManager.recordUserInteraction()
          noteEditorViewModel.updateTitle(value, vaultRepository, sessionManager.currentSession())
        },
        onBodyChange = { value ->
          sessionManager.recordUserInteraction()
          noteEditorViewModel.updateBody(value, vaultRepository, sessionManager.currentSession())
        },
        onSaveClick = {
          val session = sessionManager.currentSession() ?: return@NoteEditorScreen
          noteEditorViewModel.saveNote(
            repository = vaultRepository,
            session = session,
            onSaved = {
              sessionManager.currentSession()?.let { active ->
                dashboardViewModel.loadItems(vaultRepository, active)
              }
            },
          )
        },
        onRetryAutosave = {
          val session = sessionManager.currentSession() ?: return@NoteEditorScreen
          noteEditorViewModel.retryAutosave(vaultRepository, session)
        },
        onBackClick = {
          noteEditorViewModel.requestBack(vaultRepository, sessionManager.currentSession()) {
            leaveNoteEditor()
          }
        },
        onSaveAndLeave = {
          val session = sessionManager.currentSession() ?: return@NoteEditorScreen
          noteEditorViewModel.saveNote(
            repository = vaultRepository,
            session = session,
            onSaved = { leaveNoteEditor() },
          )
        },
        onDiscardAndLeave = {
          noteEditorViewModel.discardAndLeave { leaveNoteEditor() }
        },
        onDismissUnsavedDialog = noteEditorViewModel::dismissUnsavedDialog,
        onRequestRestoreOpenedVersion = noteEditorViewModel::requestRestoreOpenedVersion,
        onConfirmRestoreOpenedVersion = {
          noteEditorViewModel.confirmRestoreOpenedVersion(vaultRepository, sessionManager.currentSession())
        },
        onDismissRestoreVersionDialog = noteEditorViewModel::dismissRestoreVersionDialog,
        onKeepPreviousVersionAndLeave = {
          noteEditorViewModel.keepPreviousVersionAndLeave { leaveNoteEditor() }
        },
        onSaveEmptyNoteAndLeave = {
          val session = sessionManager.currentSession() ?: return@NoteEditorScreen
          noteEditorViewModel.saveEmptyNoteAndLeave(vaultRepository, session) { leaveNoteEditor() }
        },
        onDeleteNoteAndLeave = {
          val session = sessionManager.currentSession() ?: return@NoteEditorScreen
          noteEditorViewModel.deleteNoteAndLeave(vaultRepository, session) { leaveNoteEditor() }
        },
        onDismissEmptyExistingNoteDialog = noteEditorViewModel::dismissEmptyExistingNoteDialog,
        onRetrySaveAndLeave = {
          val session = sessionManager.currentSession() ?: return@NoteEditorScreen
          noteEditorViewModel.retrySaveAndLeave(vaultRepository, session) { leaveNoteEditor() }
        },
        onDismissLeaveFailedDialog = noteEditorViewModel::dismissLeaveFailedDialog,
        onLockVault = { lockVault() },
        onRequestExport = {
          noteEditorViewModel.requestExport(vaultRepository, sessionManager.currentSession())
        },
        onContinueExportWarning = noteEditorViewModel::proceedToExportReauth,
        onExportPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          noteEditorViewModel.updateExportPassphrase(value)
        },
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
      val activeSession = sessionManager.currentSession()
      if (!sessionState.isUnlocked || activeSession == null) return@composable
      val uiState by backupRecoveryViewModel.uiState.collectAsStateWithLifecycle()

      LaunchedEffect(activeSession) {
        backupRecoveryViewModel.loadLastTestRestoreDate(vaultRepository, activeSession)
      }

      val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
      ) { result ->
        // Always end the picker exception immediately upon returning from the system picker.
        sessionManager.endSystemFilePickerException()
        val uri = result.data?.data
        val session = sessionManager.currentSession()
        if (result.resultCode == Activity.RESULT_OK && uri != null && session != null) {
          backupRecoveryViewModel.startBackup(
            uri = uri,
            contentResolver = context.contentResolver,
            repository = vaultRepository,
            session = session,
            sessionManager = sessionManager,
          )
        }
      }

      val testRestorePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
      ) { uri ->
        sessionManager.endSystemFilePickerException()
        if (uri != null) {
          backupRecoveryViewModel.onTestRestoreFilePicked(uri)
        }
      }

      fun launchCreateBackupPicker() {
        val session = sessionManager.currentSession() ?: return
        if (!session.isActive) return
        val datePart = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
          addCategory(Intent.CATEGORY_OPENABLE)
          type = VaultConstants.BACKUP_MIME_TYPE
          putExtra(Intent.EXTRA_TITLE, "aegisvault-backup-$datePart${VaultConstants.BACKUP_FILE_EXTENSION}")
        }
        sessionManager.beginSystemFilePickerException(SystemPickerKind.BACKUP)
        try {
          createBackupLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
          sessionManager.endSystemFilePickerException()
          backupRecoveryViewModel.onBackupPickerUnavailable()
        } catch (_: SecurityException) {
          sessionManager.endSystemFilePickerException()
          backupRecoveryViewModel.onBackupPickerUnavailable()
        }
      }

      fun launchTestRestorePicker() {
        val session = sessionManager.currentSession() ?: return
        if (!session.isActive) return
        sessionManager.beginSystemFilePickerException(SystemPickerKind.BACKUP)
        try {
          testRestorePickerLauncher.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
          sessionManager.endSystemFilePickerException()
          backupRecoveryViewModel.onBackupPickerUnavailable()
        } catch (_: SecurityException) {
          sessionManager.endSystemFilePickerException()
          backupRecoveryViewModel.onBackupPickerUnavailable()
        }
      }

      BackupRecoveryScreen(
        uiState = uiState,
        onNavigateBack = { navController.popBackStack() },
        onLockVault = { lockVault() },
        onCreateBackupClick = { launchCreateBackupPicker() },
        onCancelBackupClick = backupRecoveryViewModel::cancelBackup,
        onTestRestoreClick = { launchTestRestorePicker() },
        onTestRecoveryInputChange = { value ->
          sessionManager.recordUserInteraction()
          backupRecoveryViewModel.updateTestRecoveryInput(value)
        },
        onToggleShowTestRecovery = backupRecoveryViewModel::toggleShowTestRecoveryInput,
        onSubmitTestRestore = {
          sessionManager.currentSession()?.let { session ->
            backupRecoveryViewModel.runTestRestore(
              contentResolver = context.contentResolver,
              repository = vaultRepository,
              session = session,
            )
          }
        },
        onDismissTestRestoreDialog = backupRecoveryViewModel::dismissTestRestoreDialog,
        onRotateRecoveryClick = backupRecoveryViewModel::openRotateRecoveryDialog,
        onRotatePassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          backupRecoveryViewModel.updateRotatePassphrase(value)
        },
        onToggleShowRotatePassphrase = backupRecoveryViewModel::toggleShowRotatePassphrase,
        onSubmitRotateReauth = {
          sessionManager.currentSession()?.let { session ->
            backupRecoveryViewModel.submitRotateReauth(vaultRepository, session)
          }
        },
        onProceedToRotateVerify = backupRecoveryViewModel::proceedToRotateVerify,
        onReturnToRotateDisplay = backupRecoveryViewModel::returnToRotateDisplay,
        onRotateChallengeChange = { idx, value ->
          sessionManager.recordUserInteraction()
          backupRecoveryViewModel.updateRotateChallengeInput(idx, value)
        },
        onVerifyRotateAndFinish = {
          sessionManager.currentSession()?.let { session ->
            backupRecoveryViewModel.verifyRotateAndFinish(vaultRepository, session)
          }
        },
        onDismissRotateDialog = backupRecoveryViewModel::dismissRotateDialog,
      )
    }

    composable(AegisRoute.ROUTE_SECURITY_SETTINGS) {
      val activeSession = sessionManager.currentSession()
      if (!sessionState.isUnlocked || activeSession == null) return@composable
      val uiState by securitySettingsViewModel.uiState.collectAsStateWithLifecycle()
      val settingsBackupManager = remember { VaultBackupManager() }
      LaunchedEffect(context, vaultRepository, sessionHolder.appPreferences, activeSession) {
        securitySettingsViewModel.syncPreferencesAndBiometricState(
          context = context,
          repository = vaultRepository,
          autosaveEnabled = sessionHolder.appPreferences.isNoteAutosaveEnabled(),
          session = activeSession,
          backupManager = settingsBackupManager,
        )
      }
      DisposableEffect(Unit) {
        onDispose {
          securitySettingsViewModel.cancelActivePrompt()
        }
      }
      SecuritySettingsScreen(
        uiState = uiState,
        onNavigateBack = { navController.popBackStack() },
        onSelectAutoLockTimeout = sessionManager::setAutoLockTimeout,
        onToggleBiometric = { enable ->
          if (enable) {
            securitySettingsViewModel.openEnableBiometricDialog()
          } else {
            securitySettingsViewModel.disableBiometric(vaultRepository)
          }
        },
        onBiometricPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          securitySettingsViewModel.updateBiometricPassphraseInput(value)
        },
        onToggleShowBiometricPassphrase = securitySettingsViewModel::toggleShowBiometricPassphrase,
        onSubmitEnableBiometric = {
          sessionManager.currentSession()?.let { session ->
            securitySettingsViewModel.submitEnableBiometric(context, vaultRepository, session)
          }
        },
        onDismissEnableBiometric = securitySettingsViewModel::dismissEnableBiometricDialog,
        onToggleNoteAutosave = { enabled ->
          sessionHolder.appPreferences.setNoteAutosaveEnabled(enabled)
          securitySettingsViewModel.updateNoteAutosaveEnabled(enabled)
          noteEditorViewModel.setAutosaveEnabled(enabled)
        },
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
      canRenderProtectedContent = { sessionState.isUnlocked && sessionManager.currentSession() != null },
    )
  }
}
