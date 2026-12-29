package com.aegisvault.app

import com.aegisvault.app.ui.screens.PageEditorActions
import com.aegisvault.app.ui.components.AutoLockWarningDialog
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.aegisvault.app.crypto.PinVerifier
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.debug.ROUTE_DEBUG_SELF_TEST
import com.aegisvault.app.debug.registerDebugDestinations
import com.aegisvault.app.login.isLogin
import com.aegisvault.app.navigation.AegisRoute
import com.aegisvault.app.platform.SecretClipboard
import com.aegisvault.app.platform.VaultPrinter
import com.aegisvault.app.ui.components.PdfPasswordDialog
import com.aegisvault.app.ui.viewmodel.ShareOutput
import com.aegisvault.app.platform.WindowSecurityState
import com.aegisvault.app.share.ShareGrantStore
import com.aegisvault.app.share.ShareIntentLauncher
import com.aegisvault.app.ui.components.HiddenFortressSection
import com.aegisvault.app.ui.components.ImportBatchDialog
import com.aegisvault.app.ui.components.IncomingShareDialog
import com.aegisvault.app.ui.components.OrganizerActions
import com.aegisvault.app.ui.components.OrganizerDialogCallbacks
import com.aegisvault.app.ui.components.OrganizerDialogsHost
import com.aegisvault.app.ui.components.ShareDialogsHost
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.screens.AddVaultChoiceScreen
import com.aegisvault.app.ui.screens.BackupRecoveryScreen
import com.aegisvault.app.ui.screens.CameraScreen
import com.aegisvault.app.ui.screens.LoginActions
import com.aegisvault.app.ui.screens.LoginScreen
import com.aegisvault.app.ui.screens.SnapScreen
import com.aegisvault.app.ui.screens.SnapSettingsSection
import com.aegisvault.app.ui.components.SplitRecoveryCard
import com.aegisvault.app.ui.viewmodel.SnapViewModel
import com.aegisvault.app.ui.viewmodel.SplitRecoveryViewModel
import androidx.compose.runtime.produceState
import com.aegisvault.app.ui.screens.CategoryScreen
import com.aegisvault.app.ui.screens.CreateVaultScreen
import com.aegisvault.app.ui.screens.HideDetailsActions
import com.aegisvault.app.ui.screens.ItemViewerScreen
import com.aegisvault.app.ui.viewer.PhotoCopyEdit
import com.aegisvault.app.ui.screens.NoteEditorScreen
import com.aegisvault.app.ui.screens.PassphraseUpdateScreen
import com.aegisvault.app.ui.screens.RestoreVaultScreen
import com.aegisvault.app.ui.screens.SecuritySettingsScreen
import com.aegisvault.app.ui.screens.TrashScreen
import com.aegisvault.app.ui.screens.UnlockScreen
import com.aegisvault.app.ui.screens.VaultChooserScreen
import com.aegisvault.app.ui.screens.VaultDashboardScreen
import com.aegisvault.app.ui.screens.WelcomeScreen
import com.aegisvault.app.ui.viewmodel.BackupRecoveryViewModel
import com.aegisvault.app.ui.viewmodel.CameraCaptureViewModel
import com.aegisvault.app.ui.viewmodel.LoginViewModel
import com.aegisvault.app.ui.viewmodel.CreateVaultError
import com.aegisvault.app.ui.viewmodel.CreateVaultViewModel
import com.aegisvault.app.ui.viewmodel.ItemFilter
import com.aegisvault.app.ui.viewmodel.ItemViewerViewModel
import com.aegisvault.app.ui.viewmodel.NoteEditorViewModel
import com.aegisvault.app.ui.viewmodel.OrganizerDialog
import com.aegisvault.app.ui.viewmodel.OrganizerMessage
import com.aegisvault.app.ui.viewmodel.OrganizerViewModel
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateViewModel
import com.aegisvault.app.ui.viewmodel.RestoreVaultViewModel
import com.aegisvault.app.ui.viewmodel.SecuritySettingsViewModel
import com.aegisvault.app.ui.viewmodel.ShareFlowViewModel
import com.aegisvault.app.ui.viewmodel.UnlockMode
import com.aegisvault.app.ui.viewmodel.UnlockViewModel
import com.aegisvault.app.ui.viewmodel.VaultDashboardViewModel
import com.aegisvault.app.ui.viewmodel.WelcomeViewModel
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.SessionBinding
import com.aegisvault.app.vault.SystemPickerKind
import com.aegisvault.app.vault.VaultBackupManager
import com.aegisvault.app.vault.VaultConstants
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultRegistrySnapshot
import com.aegisvault.app.vault.VaultRepository
import com.aegisvault.app.vault.VaultSession
import com.aegisvault.app.vault.VaultSlot
import com.aegisvault.app.vault.VaultSlotInfo
import java.nio.CharBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun vaultLabelForMode(mode: SecurityMode?): String = when (mode) {
  SecurityMode.HARDWARE_BOUND -> stringResource(R.string.vault_label_private)
  SecurityMode.STANDARD -> stringResource(R.string.vault_label_everyday)
  else -> stringResource(R.string.vault_label_damaged)
}

@Composable
private fun vaultLabelForSlotInfo(info: VaultSlotInfo?): String = when (info) {
  is VaultSlotInfo.Valid -> vaultLabelForMode(info.securityMode)
  is VaultSlotInfo.Damaged -> stringResource(R.string.vault_label_damaged)
  else -> stringResource(R.string.vault_label_everyday)
}

private fun startRouteForSnapshot(snapshot: VaultRegistrySnapshot): String {
  val existing = snapshot.existingVaults
  return when {
    existing.isEmpty() -> AegisRoute.ROUTE_WELCOME
    existing.size == 1 && existing.first() is VaultSlotInfo.Valid -> AegisRoute.ROUTE_UNLOCK
    else -> AegisRoute.ROUTE_VAULT_CHOOSER
  }
}

private const val LOST_LOCK_EVENT_WAIT_MS = 500L

@Composable
fun AegisVaultApp(
  windowSecurityState: WindowSecurityState,
  sessionHolder: VaultSessionHolder,
) {
  val context = LocalContext.current
  val appScope = rememberCoroutineScope()
  val navController = rememberNavController()
  val vaultRegistry = sessionHolder.vaultRegistry
  val sessionManager = sessionHolder.sessionManager
  val registrySnapshot by sessionHolder.registrySnapshot.collectAsStateWithLifecycle()
  val selectedSlot by sessionHolder.selectedVaultSlot.collectAsStateWithLifecycle()

  // Wait until headers have been read off the main thread before routing.
  if (!registrySnapshot.isLoaded) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { innerPadding ->
      Box(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
          Text(
            text = stringResource(R.string.vault_loading_local),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    return
  }

  val dashboardViewModel: VaultDashboardViewModel = viewModel()
  val itemViewerViewModel: ItemViewerViewModel = viewModel()
  val noteEditorViewModel: NoteEditorViewModel = viewModel()
  val backupRecoveryViewModel: BackupRecoveryViewModel = viewModel()
  val securitySettingsViewModel: SecuritySettingsViewModel = viewModel()
  val shareFlowViewModel: ShareFlowViewModel = viewModel()
  val organizerViewModel: OrganizerViewModel = viewModel()
  val cameraViewModel: CameraCaptureViewModel = viewModel()
  val loginViewModel: LoginViewModel = viewModel()
  val splitRecoveryViewModel: SplitRecoveryViewModel = viewModel()
  val snapViewModel: SnapViewModel = viewModel()
  val organizerState by organizerViewModel.uiState.collectAsStateWithLifecycle()
  val incomingShare by sessionHolder.incomingShare.collectAsStateWithLifecycle()
  val sessionState by sessionManager.state.collectAsStateWithLifecycle()
  val shareGrantActive by ShareGrantStore.isGrantActive.collectAsStateWithLifecycle()
  val shareUiState by shareFlowViewModel.uiState.collectAsStateWithLifecycle()

  // Held strictly in process memory (retained in sessionHolder across config changes).
  // Never written to saved instance state or nav arguments.
  var selectedViewerItemId by remember(sessionHolder) { mutableStateOf(sessionHolder.selectedViewerItemId) }
  var selectedNoteItemId by remember(sessionHolder) { mutableStateOf(sessionHolder.selectedNoteItemId) }
  var activeNoteSessionId by remember(sessionHolder) { mutableStateOf(sessionHolder.activeNoteEditingSessionId) }

  fun setViewerItemId(id: String?) {
    if (id == null) sessionHolder.viewerPhotoIds = emptyList()
    sessionHolder.selectedViewerItemId = id
    selectedViewerItemId = id
  }

  /** Opens [item]. The photos in [shown] can then be reached by swiping, in the same order. */
  fun openInViewer(item: DashboardVaultItem, shown: List<DashboardVaultItem>) {
    setViewerItemId(item.id)
    sessionHolder.viewerPhotoIds = if (item.metadata.type == VaultItemType.IMAGE) {
      shown.filter { it.metadata.type == VaultItemType.IMAGE && !it.isDamaged }.map { it.id }
    } else {
      emptyList()
    }
  }

  fun setNoteItemId(id: String?) {
    sessionHolder.selectedNoteItemId = id
    selectedNoteItemId = id
  }

  fun beginNoteSession(existingObjectId: String?, repo: VaultRepository?, session: VaultSession?) {
    val sid = sessionHolder.beginNoteEditingSession(existingObjectId, repo, session)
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
    shareFlowViewModel.clearOnLock()
    organizerViewModel.clearOnLock()
    cameraViewModel.clearAll()
    loginViewModel.clearAll()
    splitRecoveryViewModel.close()
    dashboardViewModel.resetTransientState()
    itemViewerViewModel.clearAll()
    noteEditorViewModel.clearAll()
    sessionHolder.clearInMemorySelection()
    setViewerItemId(null)
    clearNoteSession()
  }

  fun startShareFlow(
    item: VaultItemMetadata,
    repo: VaultRepository,
    session: VaultSession,
    onFlowFinished: (() -> Unit)? = null,
    edit: PhotoCopyEdit? = null,
    output: ShareOutput = ShareOutput.File,
  ) {
    // Pause any playing video immediately when Share is tapped.
    itemViewerViewModel.pauseVideo()
    val slot = VaultSlot.fromDirName(repo.slotId) ?: sessionHolder.selectedVaultSlot.value ?: return
    val label = context.getString(
      if (session.securityMode == SecurityMode.HARDWARE_BOUND) {
        R.string.vault_label_private
      } else {
        R.string.vault_label_everyday
      },
    )
    val canOfferBiometric = ShareFlowViewModel.isBiometricShareAllowed(context, repo, session)
    shareFlowViewModel.requestShare(
      item = item,
      repository = repo,
      session = session,
      backoffTracker = sessionHolder.backoffTrackerFor(slot),
      vaultLabel = label,
      canOfferBiometric = canOfferBiometric,
      onFlowFinished = onFlowFinished,
      edit = edit,
      output = output,
    )
  }

  val startRoute = remember(sessionHolder) {
    val existing = registrySnapshot.existingVaults
    if (existing.size == 1 && sessionHolder.selectedVaultSlot.value == null) {
      sessionHolder.selectVaultSlot(existing.first().slot)
    }
    startRouteForSnapshot(registrySnapshot)
  }

  fun lockVault(isManual: Boolean = true, postLockRoute: String? = null) {
    if (isManual && postLockRoute != null) {
      sessionHolder.pendingPostLockRoute = postLockRoute
    } else if (!isManual) {
      sessionHolder.clearPendingPostLockRoute()
    }
    backupRecoveryViewModel.cancelBackup()
    securitySettingsViewModel.cancelActivePrompt()
    // Call sessionManager.lock() FIRST so beforeLockHookWithRepository can save a dirty note
    // into the originating repository before session keys are wiped.
    // Navigation is performed solely by the lockEvents collector below so there is no race.
    sessionManager.lock(isManual = isManual)
    clearDecryptedState()
  }

  fun navigateToUnlockOrChooser() {
    val latest = sessionHolder.registrySnapshot.value
    val existing = latest.existingVaults
    when {
      existing.isEmpty() -> {
        sessionHolder.selectVaultSlot(null)
        navController.navigate(AegisRoute.ROUTE_WELCOME) {
          popUpTo(navController.graph.id) { inclusive = true }
          launchSingleTop = true
        }
      }
      existing.size == 1 && existing.first() is VaultSlotInfo.Valid -> {
        sessionHolder.selectVaultSlot(existing.first().slot)
        navController.navigate(AegisRoute.ROUTE_UNLOCK) {
          popUpTo(navController.graph.id) { inclusive = true }
          launchSingleTop = true
        }
      }
      else -> {
        navController.navigate(AegisRoute.ROUTE_VAULT_CHOOSER) {
          popUpTo(navController.graph.id) { inclusive = true }
          launchSingleTop = true
        }
      }
    }
  }

  fun switchToVaultSlot(targetSlot: VaultSlot?) {
    sessionHolder.refreshRegistrySnapshot()
    if (targetSlot != null) {
      sessionHolder.selectVaultSlot(targetSlot)
    }
    val destination = if (targetSlot != null) AegisRoute.ROUTE_UNLOCK else AegisRoute.ROUTE_VAULT_CHOOSER
    if (sessionManager.currentBinding() != null) {
      // Fully lock first; lockEvents collector performs the single navigation to destination.
      lockVault(isManual = true, postLockRoute = destination)
    } else {
      navController.navigate(destination) {
        popUpTo(navController.graph.id) { inclusive = true }
        launchSingleTop = true
      }
    }
  }

  // Register before-lock hook so dirty notes are saved encrypted into the EXACT repository that
  // owns the session BEFORE session keys are wiped.
  DisposableEffect(sessionManager, noteEditorViewModel) {
    sessionManager.setBeforeLockHookWithRepository { session, repo ->
      val originRepo = repo ?: return@setBeforeLockHookWithRepository
      if (originRepo.verifySessionMatchesRepository(session) == null) {
        noteEditorViewModel.saveDirtyNoteSynchronouslyBeforeLock(originRepo, session)
      }
    }
    onDispose {
      sessionManager.setBeforeLockHookWithRepository(null)
    }
  }

  DisposableEffect(itemViewerViewModel, noteEditorViewModel, dashboardViewModel, sessionHolder) {
    sessionHolder.onNonRotationStopPauseVideo = {
      itemViewerViewModel.pauseVideo()
    }
    itemViewerViewModel.onItemOpened = { objectIdHex, timestampMs ->
      dashboardViewModel.recordUsageInMemory(objectIdHex, timestampMs)
    }
    noteEditorViewModel.onNoteUsageUpdated = { oldId, newId, timestampMs ->
      dashboardViewModel.moveUsageInMemory(oldId, newId, timestampMs)
    }
    onDispose {
      sessionHolder.onNonRotationStopPauseVideo = null
      itemViewerViewModel.onItemOpened = null
      noteEditorViewModel.onNoteUsageUpdated = null
    }
  }

  val exportCreateDocLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult(),
  ) { result ->
    // Always cancel the narrow picker exception immediately and inspect originating session/repo.
    val pickerResult = sessionManager.endSystemFilePickerExceptionWithContext()
    val target = sessionHolder.pendingExportTarget
    val expectedSession = sessionHolder.pendingExportSession
    val expectedRepo = sessionHolder.pendingExportRepository
    sessionHolder.pendingExportTarget = null
    sessionHolder.pendingExportSession = null
    sessionHolder.pendingExportRepository = null

    val uri = result.data?.data
    val sessionValid = pickerResult.stillMatchesActiveSession &&
      pickerResult.session != null &&
      pickerResult.repository != null &&
      expectedSession === pickerResult.session &&
      expectedRepo === pickerResult.repository &&
      pickerResult.repository.verifySessionMatchesRepository(pickerResult.session) == null

    if (result.resultCode == Activity.RESULT_OK && uri != null) {
      if (!sessionValid || target == null) {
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
      val originSession = pickerResult.session
      val originRepo = pickerResult.repository
      when (target) {
        ExportTarget.VIEWER -> itemViewerViewModel.performExportWrite(
          uri = uri,
          contentResolver = context.contentResolver,
          repository = originRepo,
          session = originSession,
        )
        ExportTarget.NOTE_EDITOR -> noteEditorViewModel.performExportWrite(
          uri = uri,
          contentResolver = context.contentResolver,
          repository = originRepo,
          session = originSession,
        )
      }
    } else if (target == ExportTarget.NOTE_EDITOR) {
      noteEditorViewModel.onExportPickerCancelled()
    }
  }

  fun launchExportPicker(target: ExportTarget, item: VaultItemMetadata) {
    val binding = sessionManager.currentBinding() ?: return
    if (!binding.session.isActive) return
    sessionHolder.pendingExportTarget = target
    sessionHolder.pendingExportSession = binding.session
    sessionHolder.pendingExportRepository = binding.repository
    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
      addCategory(Intent.CATEGORY_OPENABLE)
      type = item.mimeType.ifBlank { "application/octet-stream" }
      putExtra(Intent.EXTRA_TITLE, item.name)
    }
    sessionManager.beginSystemFilePickerException(
      pickerKind = SystemPickerKind.EXPORT,
      session = binding.session,
      repository = binding.repository,
    )
    try {
      exportCreateDocLauncher.launch(intent)
    } catch (_: ActivityNotFoundException) {
      sessionManager.endSystemFilePickerExceptionWithContext()
      sessionHolder.pendingExportTarget = null
      sessionHolder.pendingExportSession = null
      sessionHolder.pendingExportRepository = null
      when (target) {
        ExportTarget.VIEWER -> itemViewerViewModel.showExportPickerUnavailable()
        ExportTarget.NOTE_EDITOR -> noteEditorViewModel.showExportPickerUnavailable()
      }
    } catch (_: SecurityException) {
      sessionManager.endSystemFilePickerExceptionWithContext()
      sessionHolder.pendingExportTarget = null
      sessionHolder.pendingExportSession = null
      sessionHolder.pendingExportRepository = null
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

  // Session-state navigation guard: never stay on a protected destination without a live active session.
  LaunchedEffect(sessionState.isUnlocked, currentRoute) {
    if (AegisRoute.isProtectedRoute(currentRoute) &&
      (!sessionState.isUnlocked || sessionManager.currentBinding() == null)
    ) {
      // Wait for lockEvents collector if a manual post-lock route is pending.
      // Navigation cancels this wait. If the lock event was lost to a rotation, continue below.
      if (sessionHolder.pendingPostLockRoute != null) {
        delay(LOST_LOCK_EVENT_WAIT_MS)
        sessionHolder.clearPendingPostLockRoute()
      }
      clearDecryptedState()
      navigateToUnlockOrChooser()
    }
  }

  // Clear typed passphrases and recovery codes on background / screen-off even when already locked.
  LaunchedEffect(sessionManager) {
    sessionManager.backgroundEvents.collect {
      sessionHolder.clearPendingPostLockRoute()
      itemViewerViewModel.clearExportPassphraseInput()
      organizerViewModel.clearTypedPassphrase()
      noteEditorViewModel.clearExportPassphraseInput()
      backupRecoveryViewModel.clearTypedSecrets()
      securitySettingsViewModel.clearSecrets()
    }
  }

  // React to any lock trigger (button, background, screen off, inactivity, picker timeout).
  // This is the single place that navigates after a lock so manual actions cannot race with it.
  LaunchedEffect(sessionManager) {
    sessionManager.lockEvents.collect {
      clearDecryptedState()
      val wasManualLock = sessionManager.consumeLastLockWasManualForNavigation()
      val intendedRoute = sessionHolder.consumePendingPostLockRoute()
      // Only switching vaults on purpose keeps a hidden Fortress visible.
      if (!wasManualLock || intendedRoute == null) sessionHolder.concealFortress()
      if (wasManualLock && intendedRoute != null) {
        navController.navigate(intendedRoute) {
          popUpTo(navController.graph.id) { inclusive = true }
          launchSingleTop = true
        }
        return@collect
      }
      val existing = sessionHolder.registrySnapshot.value.existingVaults
      val currentSlot = sessionHolder.selectedVaultSlot.value
      if (existing.size == 1 && existing.first() is VaultSlotInfo.Valid) {
        sessionHolder.selectVaultSlot(existing.first().slot)
        navController.navigate(AegisRoute.ROUTE_UNLOCK) {
          popUpTo(navController.graph.id) { inclusive = true }
          launchSingleTop = true
        }
      } else if (currentSlot != null && existing.any { it.slot == currentSlot && it is VaultSlotInfo.Valid }) {
        navController.navigate(AegisRoute.ROUTE_UNLOCK) {
          popUpTo(navController.graph.id) { inclusive = true }
          launchSingleTop = true
        }
      } else {
        navigateToUnlockOrChooser()
      }
    }
  }

  // A hidden Fortress was on screen while the app went to the background: leave the vault list.
  LaunchedEffect(registrySnapshot, currentRoute) {
    if (currentRoute == AegisRoute.ROUTE_VAULT_CHOOSER && sessionHolder.isFortressConcealed()) {
      navigateToUnlockOrChooser()
    }
  }

  // ---- Trash, folders, selection, export, and moving between vaults ----

  fun reloadItems() {
    sessionManager.currentBinding()?.let { dashboardViewModel.loadItems(it.repository, it.session) }
  }

  fun withBinding(block: (SessionBinding) -> Unit) {
    val binding = sessionManager.currentBinding() ?: return
    if (!binding.session.isActive) return
    sessionManager.recordUserInteraction()
    block(binding)
  }

  val otherVault = registrySnapshot.validVaults.firstOrNull {
    sessionState.isUnlocked && it.slot.dirName != sessionState.activeVaultSlotId
  }
  val otherVaultLabel = otherVault?.let { vaultLabelForMode(it.securityMode) }

  val exportFolderLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocumentTree(),
  ) { uri ->
    val picked = sessionManager.endSystemFilePickerExceptionWithContext()
    val current = sessionManager.currentBinding()
    if (uri != null && picked.stillMatchesActiveSession && current != null && current.session === picked.session) {
      organizerViewModel.exportToFolder(
        binding = current,
        treeUri = uri,
        resolver = context.contentResolver,
        onProgress = sessionManager::recordUserInteraction,
      )
    } else {
      organizerViewModel.cancelAuthorizedExport()
    }
  }

  val organizerActions = remember(organizerViewModel, sessionManager) {
    object : OrganizerActions {
      override fun setHomeFilter(filter: ItemFilter) = organizerViewModel.setHomeFilter(filter)
      override fun setCategoryFilter(filter: ItemFilter) = organizerViewModel.setCategoryFilter(filter)
      override fun toggleSelected(id: String) = organizerViewModel.toggleSelected(id)
      override fun select(ids: Set<String>) = organizerViewModel.select(ids)
      override fun clearSelection() = organizerViewModel.clearSelection()
      override fun openDialog(dialog: OrganizerDialog) = organizerViewModel.openDialog(dialog)
      override fun dismissMessage() = organizerViewModel.dismissMessage()
      override fun markNoticesSeen() = organizerViewModel.markNoticesSeen()
      override fun dismissNotice(index: Int) = organizerViewModel.dismissNotice(index)
      override fun setFavourite(ids: Set<String>, favourite: Boolean) =
        withBinding { organizerViewModel.setFavourite(it, ids, favourite, ::reloadItems) }
      override fun setPinned(ids: Set<String>, pinned: Boolean) =
        withBinding { organizerViewModel.setPinned(it, ids, pinned, ::reloadItems) }
      override fun openTrash() = navController.navigate(AegisRoute.ROUTE_TRASH) { launchSingleTop = true }
      override fun openCamera() = navController.navigate(AegisRoute.ROUTE_CAMERA) { launchSingleTop = true }
      override suspend fun loadThumbnail(item: DashboardVaultItem) {
        val binding = sessionManager.currentBinding() ?: return
        organizerViewModel.loadThumbnail(binding, item)
      }
    }
  }

  val activeSession = sessionManager.currentBinding()?.session
  LaunchedEffect(activeSession, sessionState.isUnlocked, sessionState.requireNewPassphrase) {
    if (sessionState.isUnlocked && !sessionState.requireNewPassphrase) {
      withBinding { organizerViewModel.refresh(it) }
    }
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
      LaunchedEffect(vaultRegistry) {
        welcomeViewModel.syncUnfinishedSetup(vaultRegistry)
      }
      WelcomeScreen(
        hasUnfinishedSetup = welcomeUiState.hasUnfinishedSetup,
        showRemoveUnfinishedDialog = welcomeUiState.showRemoveUnfinishedDialog,
        removeUnfinishedError = welcomeUiState.removeUnfinishedError,
        onRequestRemoveUnfinishedSetup = { welcomeViewModel.requestRemoveUnfinishedSetup() },
        onDismissRemoveUnfinishedSetup = welcomeViewModel::dismissRemoveUnfinishedSetup,
        onConfirmRemoveUnfinishedSetup = {
          welcomeViewModel.confirmRemoveUnfinishedSetup(vaultRegistry) {
            sessionHolder.refreshRegistrySnapshot()
          }
        },
        onCreateVaultClick = {
          navController.navigate(AegisRoute.ROUTE_CREATE_VAULT) { launchSingleTop = true }
        },
        onUnlockClick = {
          navigateToUnlockOrChooser()
        },
        onRestoreBackupClick = {
          navController.navigate(AegisRoute.ROUTE_RESTORE_VAULT) { launchSingleTop = true }
        },
      )
    }

    composable(AegisRoute.ROUTE_VAULT_CHOOSER) {
      val cleanupViewModel: WelcomeViewModel = viewModel()
      val cleanupState by cleanupViewModel.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(vaultRegistry) {
        sessionHolder.refreshRegistrySnapshot()
        cleanupViewModel.syncUnfinishedSetup(vaultRegistry)
      }
      VaultChooserScreen(
        snapshot = registrySnapshot,
        hasUnfinishedSetup = cleanupState.hasUnfinishedSetup || registrySnapshot.unfinishedSlots.isNotEmpty(),
        showRemoveUnfinishedDialog = cleanupState.showRemoveUnfinishedDialog,
        removeUnfinishedError = cleanupState.removeUnfinishedError,
        onRequestRemoveUnfinishedSetup = { cleanupViewModel.requestRemoveUnfinishedSetup() },
        onDismissRemoveUnfinishedSetup = cleanupViewModel::dismissRemoveUnfinishedSetup,
        onConfirmRemoveUnfinishedSetup = {
          cleanupViewModel.confirmRemoveUnfinishedSetup(vaultRegistry) {
            sessionHolder.refreshRegistrySnapshot()
          }
        },
        onSelectVault = { slot ->
          sessionHolder.selectVaultSlot(slot)
          navController.navigate(AegisRoute.ROUTE_UNLOCK) { launchSingleTop = true }
        },
        onAddAnotherVault = {
          navController.navigate(AegisRoute.ROUTE_CREATE_VAULT) { launchSingleTop = true }
        },
        onRestoreBackup = {
          navController.navigate(AegisRoute.ROUTE_RESTORE_VAULT) { launchSingleTop = true }
        },
      )
    }

    composable(AegisRoute.ROUTE_ADD_VAULT_CHOICE) {
      AddVaultChoiceScreen(
        onNavigateBack = {
          if (!navController.popBackStack()) {
            navigateToUnlockOrChooser()
          }
        },
        onCreateNewVault = {
          navController.navigate(AegisRoute.ROUTE_CREATE_VAULT) { launchSingleTop = true }
        },
        onRestoreFromBackup = {
          navController.navigate(AegisRoute.ROUTE_RESTORE_VAULT) { launchSingleTop = true }
        },
      )
    }

    composable(AegisRoute.ROUTE_RESTORE_VAULT) {
      val restoreVm: RestoreVaultViewModel = viewModel()
      val uiState by restoreVm.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(registrySnapshot) {
        restoreVm.syncRegistryState(registrySnapshot)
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
        onInspectBackup = { restoreVm.inspectBackup(context.contentResolver, vaultRegistry) },
        onProceedToPassphrase = restoreVm::proceedToSetPassphrase,
        onBackToStep = restoreVm::backToStep,
        onNewPassphraseChange = restoreVm::updateNewPassphrase,
        onConfirmPassphraseChange = restoreVm::updateConfirmPassphrase,
        onToggleShowPassphrase = restoreVm::toggleShowPassphrase,
        onStartRestore = {
          restoreVm.startRestore(
            contentResolver = context.contentResolver,
            registry = vaultRegistry,
            onRestoreRunningChanged = sessionHolder::setRestoreInProgress,
            onSuccess = { sessionHolder.refreshRegistrySnapshot() },
          )
        },
        onConfirmFortressDowngrade = {
          restoreVm.confirmDowngradeAndRestore(
            contentResolver = context.contentResolver,
            registry = vaultRegistry,
            onRestoreRunningChanged = sessionHolder::setRestoreInProgress,
            onSuccess = { sessionHolder.refreshRegistrySnapshot() },
          )
        },
        onRetryFortressRestore = {
          restoreVm.retryFortressRestore(
            contentResolver = context.contentResolver,
            registry = vaultRegistry,
            onRestoreRunningChanged = sessionHolder::setRestoreInProgress,
            onSuccess = { sessionHolder.refreshRegistrySnapshot() },
          )
        },
        onDismissFortressDowngrade = restoreVm::dismissFortressDowngradeDialog,
        onRestoreHealthyItems = {
          restoreVm.restoreHealthyItems(
            contentResolver = context.contentResolver,
            registry = vaultRegistry,
            onRestoreRunningChanged = sessionHolder::setRestoreInProgress,
            onSuccess = { sessionHolder.refreshRegistrySnapshot() },
          )
        },
        onDismissDamagedRestore = restoreVm::dismissDamagedRestore,
        onGoToUnlock = {
          restoreVm.clearAll()
          sessionHolder.refreshRegistrySnapshot()
          navigateToUnlockOrChooser()
        },
      )
    }

    composable(AegisRoute.ROUTE_CREATE_VAULT) {
      val createVaultViewModel: CreateVaultViewModel = viewModel()
      val uiState by createVaultViewModel.uiState.collectAsStateWithLifecycle()
      val targetSlot = remember(vaultRegistry) { vaultRegistry.findFreeSlot() }
      val targetRepository = remember(targetSlot, vaultRegistry) {
        targetSlot?.let { vaultRegistry.repositoryFor(it) }
      }
      LaunchedEffect(vaultRegistry) {
        val snap = withContext(Dispatchers.IO) { vaultRegistry.snapshot() }
        createVaultViewModel.configureForAllowedModes(
          allowedModes = snap.allowedModesForNewVault(),
          isSecondVault = snap.existingVaults.isNotEmpty(),
        )
      }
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
        if (uiState.errorType == CreateVaultError.CREATED_LOCKED_AFTER_BACKGROUND &&
          targetRepository?.vaultExists() == true
        ) {
          createVaultViewModel.clearSensitiveState(lockPendingSession = true)
          sessionHolder.refreshRegistrySnapshot()
          targetSlot?.let { sessionHolder.selectVaultSlot(it) }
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
            sessionHolder.refreshRegistrySnapshot()
            if (navController.previousBackStackEntry != null) {
              navController.popBackStack()
            } else {
              navigateToUnlockOrChooser()
            }
          }
        },
        onSelectMode = createVaultViewModel::selectSecurityMode,
        onUseStandardMode = createVaultViewModel::switchToStandardMode,
        onPassphraseChange = createVaultViewModel::updatePassphrase,
        onConfirmPassphraseChange = createVaultViewModel::updateConfirmPassphrase,
        onToggleShowPassphrase = createVaultViewModel::toggleShowPassphrase,
        onSubmitCreateVault = {
          val repo = targetRepository ?: return@CreateVaultScreen
          createVaultViewModel.createVault(repo, sessionManager)
        },
        onGoToUnlock = {
          createVaultViewModel.clearSensitiveState(lockPendingSession = true)
          sessionHolder.refreshRegistrySnapshot()
          navigateToUnlockOrChooser()
        },
        onProceedToVerification = createVaultViewModel::proceedToVerification,
        onReturnToRecoveryDisplay = createVaultViewModel::returnToRecoveryDisplay,
        onChallengeInputChange = createVaultViewModel::updateChallengeInput,
        onVerifyRecoveryAndFinish = {
          val repo = targetRepository ?: return@CreateVaultScreen
          val slot = targetSlot ?: return@CreateVaultScreen
          createVaultViewModel.verifyRecoveryAndFinish(repo, sessionManager) {
            sessionHolder.selectVaultSlot(slot)
            sessionHolder.refreshRegistrySnapshot()
            navigateToDashboard()
          }
        },
      )
    }

    composable(AegisRoute.ROUTE_UNLOCK) {
      val unlockViewModel: UnlockViewModel = viewModel()
      val uiState by unlockViewModel.uiState.collectAsStateWithLifecycle()
      val cleanupViewModel: WelcomeViewModel = viewModel()
      val cleanupState by cleanupViewModel.uiState.collectAsStateWithLifecycle()
      val resolvedSlot = selectedSlot ?: registrySnapshot.existingVaults.firstOrNull()?.slot
      val slotInfo = resolvedSlot?.let { registrySnapshot.infoFor(it) }
      val unlockRepository = resolvedSlot?.let { vaultRegistry.repositoryFor(it) }
      val unlockLabel = vaultLabelForSlotInfo(slotInfo)
      val showSwitchVault = registrySnapshot.existingVaults.size > 1
      val showAddAnotherVault = registrySnapshot.existingVaults.size == 1 && registrySnapshot.canAddAnotherVault

      LaunchedEffect(vaultRegistry, registrySnapshot) {
        cleanupViewModel.syncUnfinishedSetup(vaultRegistry)
      }

      LaunchedEffect(sessionState.exportLockedWhilePickerOpen) {
        if (sessionState.exportLockedWhilePickerOpen) {
          sessionManager.consumeExportLockedNotice()
          unlockViewModel.showExportLockedNotice()
        }
      }
      LaunchedEffect(resolvedSlot, context) {
        if (resolvedSlot != null && unlockRepository != null) {
          unlockViewModel.bindToVault(
            slotId = resolvedSlot.dirName,
            tracker = sessionHolder.backoffTrackerFor(resolvedSlot),
          )
          unlockViewModel.syncBiometricAvailability(context, unlockRepository)
          val wasManualLock = sessionManager.consumeLastLockWasManual()
          // Fingerprint unlock prompt is allowed ONLY on the Everyday vault's Unlock screen.
          val isEverydayVault = slotInfo is VaultSlotInfo.Valid && slotInfo.securityMode == SecurityMode.STANDARD
          if (isEverydayVault && unlockViewModel.shouldAutoPromptBiometric(wasManualLock, resolvedSlot.dirName)) {
            unlockViewModel.startBiometricUnlock(context, unlockRepository, sessionManager) {
              navigateToDashboard()
            }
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
      val canSnap by produceState(false, unlockRepository, slotInfo) {
        val isBlackbox = slotInfo is VaultSlotInfo.Valid && slotInfo.securityMode == SecurityMode.STANDARD
        value = isBlackbox && unlockRepository != null &&
          withContext(Dispatchers.IO) { unlockRepository.snapInbox.isEnabled() }
      }
      UnlockScreen(
        uiState = uiState,
        onSnapClick = if (canSnap) {
          {
            unlockViewModel.cancelBiometricPrompt()
            unlockViewModel.clearInput()
            snapViewModel.reset()
            navController.navigate(AegisRoute.ROUTE_SNAP) { launchSingleTop = true }
          }
        } else {
          null
        },
        vaultLabel = unlockLabel,
        showSwitchVault = showSwitchVault,
        showAddAnotherVault = showAddAnotherVault,
        hasUnfinishedSetup = cleanupState.hasUnfinishedSetup || registrySnapshot.unfinishedSlots.isNotEmpty(),
        shareGrantActive = shareGrantActive,
        onStopSharing = { ShareGrantStore.endGrant(context) },
        showRemoveUnfinishedDialog = cleanupState.showRemoveUnfinishedDialog,
        removeUnfinishedError = cleanupState.removeUnfinishedError,
        onRequestRemoveUnfinishedSetup = { cleanupViewModel.requestRemoveUnfinishedSetup() },
        onDismissRemoveUnfinishedSetup = cleanupViewModel::dismissRemoveUnfinishedSetup,
        onConfirmRemoveUnfinishedSetup = {
          cleanupViewModel.confirmRemoveUnfinishedSetup(vaultRegistry) {
            sessionHolder.refreshRegistrySnapshot()
          }
        },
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
          val repo = unlockRepository ?: return@UnlockScreen
          unlockViewModel.unlock(
            repository = repo,
            sessionManager = sessionManager,
            revealFortress = { mode, chars ->
              // Looks like any other attempt until it matches. It opens nothing: Fortress still
              // needs its own passphrase afterwards.
              val matches = if (mode == UnlockMode.PASSPHRASE) {
                PinVerifier.isPinFormat(CharBuffer.wrap(chars)) && sessionHolder.fortressPinMatches(chars)
              } else {
                sessionHolder.fortressRecoveryCodeMatches(chars)
              }
              if (matches) sessionHolder.revealFortress()
              matches
            },
          ) { _, requireNewPassphrase ->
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
          val repo = unlockRepository ?: return@UnlockScreen
          unlockViewModel.startBiometricUnlock(context, repo, sessionManager) {
            navigateToDashboard()
          }
        },
        onDismissExportLockedNotice = unlockViewModel::dismissExportLockedNotice,
        onSwitchVaultClick = {
          unlockViewModel.clearInput()
          switchToVaultSlot(null)
        },
        onAddAnotherVaultClick = {
          unlockViewModel.clearInput()
          navController.navigate(AegisRoute.ROUTE_ADD_VAULT_CHOICE) { launchSingleTop = true }
        },
        onGoToCreateVault = {
          unlockViewModel.clearInput()
          navController.navigate(AegisRoute.ROUTE_CREATE_VAULT) { launchSingleTop = true }
        },
      )
    }

    composable(AegisRoute.ROUTE_RECOVERY_NEW_PASSPHRASE) {
      val binding = sessionManager.currentBinding()
      if (!sessionState.isUnlocked || binding == null) return@composable
      val activeLabel = vaultLabelForMode(binding.session.securityMode)
      val vm: PassphraseUpdateViewModel = viewModel()
      val uiState by vm.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(sessionManager) {
        sessionManager.backgroundEvents.collect { vm.clear() }
      }
      PassphraseUpdateScreen(
        isRecoveryReset = true,
        uiState = uiState,
        vaultLabel = activeLabel,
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
          val current = sessionManager.currentBinding()
          if (current == null) {
            lockVault()
          } else {
            vm.saveAfterRecovery(current.repository, current.session) {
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
      val binding = sessionManager.currentBinding()
      if (!sessionState.isUnlocked || binding == null) return@composable
      val activeLabel = vaultLabelForMode(binding.session.securityMode)
      val vm: PassphraseUpdateViewModel = viewModel()
      val uiState by vm.uiState.collectAsStateWithLifecycle()
      LaunchedEffect(sessionManager) {
        sessionManager.backgroundEvents.collect { vm.clear() }
      }
      PassphraseUpdateScreen(
        isRecoveryReset = false,
        uiState = uiState,
        vaultLabel = activeLabel,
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
        onSubmit = {
          val current = sessionManager.currentBinding() ?: return@PassphraseUpdateScreen
          vm.changePassphrase(current.repository, sessionHolder.backoffTrackerFor(current.repository))
        },
      )
    }

    composable(AegisRoute.ROUTE_DASHBOARD) {
      val binding = sessionManager.currentBinding()
      if (!sessionState.isUnlocked || binding == null) return@composable
      val activeLabel = vaultLabelForMode(binding.session.securityMode)
      val uiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()

      LaunchedEffect(binding.session, binding.repository) {
        dashboardViewModel.loadItems(binding.repository, binding.session)
        snapViewModel.importWaiting(binding) { result ->
          if (result.remaining > 0) {
            organizerViewModel.showMessage(
              OrganizerMessage(R.string.snap_import_failed, listOf(result.remaining), isError = true),
            )
          } else if (result.imported > 0) {
            organizerViewModel.showMessage(OrganizerMessage(R.string.snap_imported, listOf(result.imported)))
          }
          if (result.imported > 0) reloadItems()
        }
      }

      VaultDashboardScreen(
        uiState = uiState,
        vaultLabel = activeLabel,
        importLockedNotice = sessionState.importLockedWhilePickerOpen,
        onDismissImportLockedNotice = sessionManager::consumeImportLockedNotice,
        recoveryWithoutPassphraseNotice = sessionState.recoveryWithoutPassphraseNotice,
        shareGrantActive = shareGrantActive,
        onStopSharing = { ShareGrantStore.endGrant(context) },
        onShareItem = { item ->
          if (item.isDamaged) return@VaultDashboardScreen
          val current = sessionManager.currentBinding() ?: return@VaultDashboardScreen
          startShareFlow(item.metadata, current.repository, current.session)
        },
        onSearchQueryChange = { value ->
          dashboardViewModel.updateSearchQuery(value)
          withBinding { organizerViewModel.searchNotes(it, value) }
        },
        onClearSearch = {
          dashboardViewModel.clearSearchQuery()
          withBinding { organizerViewModel.searchNotes(it, "") }
        },
        organizer = organizerState,
        organizerActions = organizerActions,
        onOpenCategory = { category ->
          sessionManager.recordUserInteraction()
          organizerViewModel.setCategoryFilter(ItemFilter.All)
          navController.navigate(AegisRoute.categoryRoute(category)) { launchSingleTop = true }
        },
        onRetryLoad = {
          sessionManager.currentBinding()?.let { current ->
            dashboardViewModel.loadItems(current.repository, current.session)
          }
        },
        onDismissBannerError = dashboardViewModel::dismissBannerError,
        onRequestRename = dashboardViewModel::openRenameDialog,
        onRenameInputChange = { value ->
          sessionManager.recordUserInteraction()
          dashboardViewModel.updateRenameInput(value)
        },
        onConfirmRename = {
          sessionManager.currentBinding()?.let { current ->
            dashboardViewModel.confirmRename(current.repository, current.session)
          }
        },
        onDismissRename = dashboardViewModel::dismissRenameDialog,
        onRequestDelete = dashboardViewModel::openDeleteDialog,
        onConfirmDelete = {
          sessionManager.currentBinding()?.let { current ->
            dashboardViewModel.confirmDelete(current.repository, current.session)
          }
        },
        onDismissDelete = dashboardViewModel::dismissDeleteDialog,
        onDamagedItemClick = dashboardViewModel::openDamagedDialog,
        onDismissDamagedDialog = dashboardViewModel::dismissDamagedDialog,
        onOpenItem = { item ->
          val current = sessionManager.currentBinding() ?: return@VaultDashboardScreen
          if (item.metadata.isLogin) {
            loginViewModel.open(current, item.id)
            navController.navigate(AegisRoute.ROUTE_LOGIN) { launchSingleTop = true }
          } else if (item.metadata.type == VaultItemType.NOTE) {
            beginNoteSession(item.id, current.repository, current.session)
            navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) { launchSingleTop = true }
          } else {
            val shown = if (uiState.searchQuery.isNotBlank()) {
              uiState.searchResults(organizerState.contentMatchIds)
            } else {
              uiState.itemsForFilter(organizerState.homeFilter)
            }
            openInViewer(item, shown)
            navController.navigate(AegisRoute.ROUTE_ITEM_VIEWER) { launchSingleTop = true }
          }
        },
        onOpenBackupRecovery = {
          navController.navigate(AegisRoute.ROUTE_BACKUP_RECOVERY) { launchSingleTop = true }
        },
        onOpenSettings = {
          navController.navigate(AegisRoute.ROUTE_SECURITY_SETTINGS) { launchSingleTop = true }
        },
        onLockVault = { lockVault() },
      )
      // Files saved with "Share to AegisVault" are imported from the home screen.
      uiState.importBatch?.let { batch ->
        ImportBatchDialog(
          batch = batch,
          onCancel = dashboardViewModel::cancelImport,
          onDismiss = dashboardViewModel::dismissImportSummary,
        )
      }
    }

    composable(
      route = AegisRoute.ROUTE_CATEGORY,
      arguments = listOf(navArgument(AegisRoute.ARG_CATEGORY) { type = NavType.StringType }),
    ) { backStackEntry ->
      val binding = sessionManager.currentBinding()
      if (!sessionState.isUnlocked || binding == null) return@composable
      val category = VaultCategory.fromRouteArg(backStackEntry.arguments?.getString(AegisRoute.ARG_CATEGORY))
      if (category == null) {
        LaunchedEffect(Unit) {
          navController.popBackStack()
        }
        return@composable
      }
      val uiState by dashboardViewModel.uiState.collectAsStateWithLifecycle()
      val (initialScrollIndex, initialScrollOffset) = remember(category) {
        dashboardViewModel.getScrollPosition(category.name)
      }

      LaunchedEffect(binding.session, binding.repository) {
        dashboardViewModel.loadItems(binding.repository, binding.session)
      }

      var photoGrid by remember { mutableStateOf(sessionHolder.appPreferences.isPhotoGridEnabled()) }

      val categoryPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
      ) { uris ->
        // Always cancel the narrow picker exception and verify the originating session/repo.
        val pickerResult = sessionManager.endSystemFilePickerExceptionWithContext()
        val originSession = pickerResult.session
        val originRepo = pickerResult.repository
        if (
          uris.isNotEmpty() &&
          pickerResult.stillMatchesActiveSession &&
          originSession != null &&
          originRepo != null &&
          originRepo.verifySessionMatchesRepository(originSession) == null
        ) {
          dashboardViewModel.startImport(
            uris = uris,
            contentResolver = context.contentResolver,
            vaultRepository = originRepo,
            session = originSession,
            expectedCategory = category,
            offerRemovingOriginals = true,
          )
        }
      }

      fun launchCategoryImportPicker() {
        val current = sessionManager.currentBinding() ?: return
        if (!current.session.isActive) return
        val mimeTypes = when (category) {
          VaultCategory.IMAGES -> VaultConstants.IMAGE_IMPORT_MIME_TYPES
          VaultCategory.DOCUMENTS -> VaultConstants.DOCUMENT_IMPORT_MIME_TYPES
          VaultCategory.VIDEOS -> VaultConstants.VIDEO_IMPORT_MIME_TYPES
          VaultCategory.NOTES, VaultCategory.LOGINS -> return
        }
        sessionManager.beginSystemFilePickerException(
          pickerKind = SystemPickerKind.IMPORT,
          session = current.session,
          repository = current.repository,
        )
        try {
          categoryPickerLauncher.launch(mimeTypes)
        } catch (_: ActivityNotFoundException) {
          sessionManager.endSystemFilePickerExceptionWithContext()
          dashboardViewModel.showPickerUnavailableError()
        } catch (_: SecurityException) {
          sessionManager.endSystemFilePickerExceptionWithContext()
          dashboardViewModel.showPickerUnavailableError()
        }
      }

      CategoryScreen(
        category = category,
        uiState = uiState,
        organizer = organizerState,
        organizerActions = organizerActions,
        canMoveToOtherVault = otherVault != null,
        photoGrid = photoGrid,
        onPhotoGridChange = { enabled ->
          sessionManager.recordUserInteraction()
          photoGrid = enabled
          sessionHolder.appPreferences.setPhotoGridEnabled(enabled)
        },
        initialScrollIndex = initialScrollIndex,
        initialScrollOffset = initialScrollOffset,
        onSaveScrollPosition = { index, offset ->
          dashboardViewModel.saveScrollPosition(category.name, index, offset)
        },
        onNavigateBack = {
          organizerViewModel.clearSelection()
          navController.popBackStack()
        },
        onSelectSortOrder = { order ->
          sessionManager.recordUserInteraction()
          dashboardViewModel.selectSortOrder(category, order)
        },
        onAddClick = {
          sessionManager.recordUserInteraction()
          if (category == VaultCategory.NOTES) {
            val current = sessionManager.currentBinding() ?: return@CategoryScreen
            beginNoteSession(null, current.repository, current.session)
            navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) { launchSingleTop = true }
          } else if (category == VaultCategory.LOGINS) {
            loginViewModel.openNew()
            navController.navigate(AegisRoute.ROUTE_LOGIN) { launchSingleTop = true }
          } else {
            launchCategoryImportPicker()
          }
        },
        onCancelImport = dashboardViewModel::cancelImport,
        onDismissImportSummary = dashboardViewModel::dismissImportSummary,
        onRemoveOriginals = {
          sessionManager.currentBinding()?.let { current ->
            dashboardViewModel.removeOriginals(context.contentResolver, current.repository, current.session)
          }
        },
        onRetryLoad = {
          sessionManager.currentBinding()?.let { current ->
            dashboardViewModel.loadItems(current.repository, current.session)
          }
        },
        onDismissBannerError = dashboardViewModel::dismissBannerError,
        onRequestRename = dashboardViewModel::openRenameDialog,
        onRenameInputChange = { value ->
          sessionManager.recordUserInteraction()
          dashboardViewModel.updateRenameInput(value)
        },
        onConfirmRename = {
          sessionManager.currentBinding()?.let { current ->
            dashboardViewModel.confirmRename(current.repository, current.session)
          }
        },
        onDismissRename = dashboardViewModel::dismissRenameDialog,
        onRequestDelete = dashboardViewModel::openDeleteDialog,
        onConfirmDelete = {
          sessionManager.currentBinding()?.let { current ->
            dashboardViewModel.confirmDelete(current.repository, current.session)
          }
        },
        onDismissDelete = dashboardViewModel::dismissDeleteDialog,
        onDamagedItemClick = dashboardViewModel::openDamagedDialog,
        onDismissDamagedDialog = dashboardViewModel::dismissDamagedDialog,
        onOpenItem = { item ->
          val current = sessionManager.currentBinding() ?: return@CategoryScreen
          if (item.metadata.isLogin) {
            loginViewModel.open(current, item.id)
            navController.navigate(AegisRoute.ROUTE_LOGIN) { launchSingleTop = true }
          } else if (item.metadata.type == VaultItemType.NOTE) {
            beginNoteSession(item.id, current.repository, current.session)
            navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) { launchSingleTop = true }
          } else {
            openInViewer(item, uiState.itemsForCategory(category, organizerState.categoryFilter))
            navController.navigate(AegisRoute.ROUTE_ITEM_VIEWER) { launchSingleTop = true }
          }
        },
        onShareItem = { item ->
          if (item.isDamaged) return@CategoryScreen
          val current = sessionManager.currentBinding() ?: return@CategoryScreen
          startShareFlow(item.metadata, current.repository, current.session)
        },
        onLockVault = { lockVault() },
      )
    }

    composable(AegisRoute.ROUTE_TRASH) {
      if (!sessionState.isUnlocked || sessionManager.currentBinding() == null) return@composable
      LaunchedEffect(Unit) { withBinding { organizerViewModel.refresh(it) } }
      TrashScreen(
        state = organizerState,
        nowEpochMs = remember(organizerState.trash) { System.currentTimeMillis() },
        onNavigateBack = { navController.popBackStack() },
        onLockVault = { lockVault() },
        onRestore = { id -> withBinding { organizerViewModel.restoreFromTrash(it, setOf(id), ::reloadItems) } },
        onOpenDialog = organizerViewModel::openDialog,
        onDismissMessage = organizerViewModel::dismissMessage,
      )
    }

    composable(AegisRoute.ROUTE_LOGIN) {
      val binding = sessionManager.currentBinding()
      if (!sessionState.isUnlocked || binding == null) return@composable
      val loginState by loginViewModel.uiState.collectAsStateWithLifecycle()

      fun leave() {
        if (navController.currentDestination?.route == AegisRoute.ROUTE_LOGIN) navController.popBackStack()
        loginViewModel.clearAll()
      }

      if (!loginState.isOpen) return@composable
      LoginScreen(
        state = loginState,
        isFortress = binding.session.securityMode == SecurityMode.HARDWARE_BOUND,
        actions = LoginActions(
          onEdit = loginViewModel::startEditing,
          onChange = { change ->
            sessionManager.recordUserInteraction()
            loginViewModel.edit(change)
          },
          onTogglePassword = loginViewModel::toggleShowPassword,
          onGenerate = loginViewModel::generatePassword,
          onStartScan = {
            sessionManager.recordUserInteraction()
            loginViewModel.startScan()
          },
          onScanned = { text ->
            sessionManager.recordUserInteraction()
            loginViewModel.onScanned(text)
          },
          onCancelScan = loginViewModel::cancelScan,
          onCopy = { secret -> loginViewModel.showCopied(SecretClipboard.copy(context, secret)) },
          onSave = { withBinding { loginViewModel.save(it, onSaved = ::reloadItems) } },
          onBack = { loginViewModel.requestBack(::leave) },
          onDismissDiscard = loginViewModel::dismissDiscard,
          onConfirmDiscard = { loginViewModel.confirmDiscard(::leave) },
          onOpenAsText = {
            val current = sessionManager.currentBinding()
            val itemId = loginState.itemId
            if (current != null && itemId != null) {
              leave()
              beginNoteSession(itemId, current.repository, current.session)
              navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) { launchSingleTop = true }
            }
          },
          onLockVault = { lockVault() },
        ),
      )
    }

    composable(AegisRoute.ROUTE_CAMERA) {
      if (!sessionState.isUnlocked || sessionManager.currentBinding() == null) return@composable
      val cameraState by cameraViewModel.uiState.collectAsStateWithLifecycle()
      val cameraEditorActions = remember(cameraViewModel) {
        PageEditorActions(
          onCropChange = cameraViewModel::updateCrop,
          onRotate = cameraViewModel::rotateEditor,
          onApply = cameraViewModel::applyEdit,
          onRemove = cameraViewModel::removeEditedPage,
          onCancel = cameraViewModel::closeEditor,
        )
      }
      CameraScreen(
        uiState = cameraState,
        onCaptureStarted = {
          sessionManager.recordUserInteraction()
          cameraViewModel.onCaptureStarted()
          cameraViewModel.currentEpoch()
        },
        onCaptured = cameraViewModel::onCaptured,
        onCaptureFailed = cameraViewModel::onCaptureFailed,
        onEditPage = { index ->
          sessionManager.recordUserInteraction()
          cameraViewModel.openEditor(index)
        },
        editorActions = cameraEditorActions,
        onSave = { asPdf ->
          withBinding { binding ->
            cameraViewModel.save(binding, asPdf) { count ->
              organizerViewModel.showMessage(
                OrganizerMessage(if (asPdf) R.string.camera_saved_pdf else R.string.camera_saved_photos, listOf(count)),
              )
              reloadItems()
              if (navController.currentDestination?.route == AegisRoute.ROUTE_CAMERA) navController.popBackStack()
            }
          }
        },
        onNavigateBack = {
          cameraViewModel.clearAll()
          navController.popBackStack()
        },
        onLockVault = { lockVault() },
      )
    }

    composable(AegisRoute.ROUTE_ITEM_VIEWER) {
      val binding = sessionManager.currentBinding()
      if (!sessionState.isUnlocked || binding == null) return@composable
      val activeLabel = vaultLabelForMode(binding.session.securityMode)
      val uiState by itemViewerViewModel.uiState.collectAsStateWithLifecycle()
      val targetId = selectedViewerItemId
      val photoIds = sessionHolder.viewerPhotoIds

      LaunchedEffect(binding.session, binding.repository, targetId) {
        if (targetId != null) {
          itemViewerViewModel.loadItem(binding.repository, binding.session, targetId)
        }
      }

      DisposableEffect(itemViewerViewModel, sessionManager) {
        itemViewerViewModel.onVideoPlayingChanged = { playing ->
          sessionManager.setVideoPlaybackActive(playing)
        }
        onDispose {
          val isConfigChange = (context as? Activity)?.isChangingConfigurations == true ||
            generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
              .filterIsInstance<Activity>()
              .firstOrNull()?.isChangingConfigurations == true
          if (!isConfigChange) {
            itemViewerViewModel.onVideoPlayingChanged = null
            sessionManager.setVideoPlaybackActive(false)
            itemViewerViewModel.clearAll()
          }
        }
      }

      var askPdfPassword by remember { mutableStateOf(false) }
      ItemViewerScreen(
        uiState = uiState,
        vaultLabel = activeLabel,
        onNavigateBack = {
          sessionManager.setVideoPlaybackActive(false)
          itemViewerViewModel.clearAll()
          setViewerItemId(null)
          navController.popBackStack()
        },
        onLockVault = { lockVault() },
        onSelectPdfPage = itemViewerViewModel::goToPdfPage,
        onEditNoteClick = {
          val noteId = uiState.item?.objectFileName() ?: return@ItemViewerScreen
          val current = sessionManager.currentBinding() ?: return@ItemViewerScreen
          sessionManager.setVideoPlaybackActive(false)
          itemViewerViewModel.clearAll()
          setViewerItemId(null)
          beginNoteSession(noteId, current.repository, current.session)
          navController.navigate(AegisRoute.ROUTE_NOTE_EDITOR) {
            popUpTo(AegisRoute.ROUTE_ITEM_VIEWER) { inclusive = true }
            launchSingleTop = true
          }
        },
        onRequestExport = itemViewerViewModel::requestExport,
        onRequestShare = {
          val item = uiState.item ?: return@ItemViewerScreen
          val current = sessionManager.currentBinding() ?: return@ItemViewerScreen
          startShareFlow(item, current.repository, current.session)
        },
        onRequestPrint = {
          sessionManager.currentBinding()?.let { current ->
            uiState.item?.let { startShareFlow(it, current.repository, current.session, output = ShareOutput.Print) }
          }
        },
        onRequestPasswordPdf = { askPdfPassword = true },
        isShowingOnly = sessionHolder.isShowingOneItem,
        onStartShowingOnly = {
          sessionManager.recordUserInteraction()
          sessionHolder.isShowingOneItem = true
        },
        onContinueExportWarning = itemViewerViewModel::proceedToExportReauth,
        onExportPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          itemViewerViewModel.updateExportPassphrase(value)
        },
        onToggleExportPassphraseVisibility = itemViewerViewModel::toggleExportPassphraseVisibility,
        onSubmitExportReauth = {
          val current = sessionManager.currentBinding() ?: return@ItemViewerScreen
          itemViewerViewModel.verifyPassphraseForExport(
            current.repository,
            sessionHolder.backoffTrackerFor(current.repository),
          ) { item ->
            launchExportPicker(ExportTarget.VIEWER, item)
          }
        },
        onDismissExportDialog = itemViewerViewModel::dismissExportDialog,
        onDismissExportStatus = itemViewerViewModel::dismissExportStatusMessage,
        onAttachVideoSurface = itemViewerViewModel::attachVideoSurface,
        onToggleVideoPlayPause = {
          sessionManager.recordUserInteraction()
          itemViewerViewModel.toggleVideoPlayPause()
        },
        onPauseVideo = itemViewerViewModel::pauseVideo,
        onSeekVideo = { pos ->
          sessionManager.recordUserInteraction()
          itemViewerViewModel.seekVideoTo(pos)
        },
        onPollVideoPosition = itemViewerViewModel::pollVideoPosition,
        photoIndex = photoIds.indexOf(targetId),
        photoCount = photoIds.size,
        onSelectPhoto = { index ->
          photoIds.getOrNull(index)?.let { id ->
            sessionManager.recordUserInteraction()
            setViewerItemId(id)
          }
        },
        onShowDetails = {
          uiState.item?.let { organizerViewModel.openDialog(OrganizerDialog.Details(it)) }
        },
        onOpenHideDetails = {
          sessionManager.recordUserInteraction()
          itemViewerViewModel.openHideDetails()
        },
        hideDetailsActions = HideDetailsActions(
          onAddBox = { box ->
            sessionManager.recordUserInteraction()
            itemViewerViewModel.addHiddenBox(box)
          },
          onUndo = itemViewerViewModel::undoHiddenBox,
          onWatermarkChange = { text ->
            sessionManager.recordUserInteraction()
            itemViewerViewModel.updateWatermark(text)
          },
          onShareCopy = {
            val item = uiState.item
            val edit = uiState.hideDetails
            val current = sessionManager.currentBinding()
            if (item != null && edit != null && !edit.isEmpty && current != null) {
              startShareFlow(item, current.repository, current.session, edit = edit)
            }
          },
          onClose = itemViewerViewModel::closeHideDetails,
        ),
      )
      if (askPdfPassword && !sessionHolder.isShowingOneItem) {
        PdfPasswordDialog(
          onUserInput = sessionManager::recordUserInteraction,
          onConfirm = { password ->
            askPdfPassword = false
            val item = uiState.item
            val current = sessionManager.currentBinding()
            if (item != null && current != null) {
              startShareFlow(item, current.repository, current.session, output = ShareOutput.PasswordPdf(password))
            }
          },
          onDismiss = { askPdfPassword = false },
        )
      }
    }

    composable(AegisRoute.ROUTE_NOTE_EDITOR) {
      val binding = sessionManager.currentBinding()
      if (!sessionState.isUnlocked || binding == null) return@composable
      val activeLabel = vaultLabelForMode(binding.session.securityMode)
      val uiState by noteEditorViewModel.uiState.collectAsStateWithLifecycle()
      val noteId = selectedNoteItemId
      val editingSessionId = activeNoteSessionId ?: remember(sessionHolder) {
        sessionHolder.beginNoteEditingSession(noteId, binding.repository, binding.session).also {
          activeNoteSessionId = it
        }
      }
      val originRepo = sessionHolder.pendingNoteEditorRepository ?: binding.repository
      val originSession = sessionHolder.pendingNoteEditorSession ?: binding.session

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

      LaunchedEffect(originSession, originRepo, editingSessionId) {
        if (noteId != null) {
          noteEditorViewModel.loadExistingNote(
            repository = originRepo,
            session = originSession,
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
        sessionManager.currentBinding()?.let { current ->
          dashboardViewModel.loadItems(current.repository, current.session)
        }
        if (navController.currentDestination?.route == AegisRoute.ROUTE_NOTE_EDITOR) {
          navController.popBackStack()
        }
      }

      fun shareNote(output: ShareOutput) {
        noteEditorViewModel.prepareForShare(originRepo, originSession) { savedItem ->
          val current = sessionManager.currentBinding() ?: run {
            noteEditorViewModel.resumeAutosaveAfterShare()
            return@prepareForShare
          }
          if (current.repository !== originRepo || current.session !== originSession) {
            noteEditorViewModel.resumeAutosaveAfterShare()
            return@prepareForShare
          }
          startShareFlow(
            item = savedItem,
            repo = originRepo,
            session = originSession,
            output = output,
            onFlowFinished = { noteEditorViewModel.resumeAutosaveAfterShare() },
          )
        }
      }

      var askPdfPassword by remember { mutableStateOf(false) }
      if (askPdfPassword) {
        PdfPasswordDialog(
          onUserInput = sessionManager::recordUserInteraction,
          onConfirm = { password ->
            askPdfPassword = false
            shareNote(ShareOutput.PasswordPdf(password))
          },
          onDismiss = { askPdfPassword = false },
        )
      }
      NoteEditorScreen(
        uiState = uiState,
        vaultLabel = activeLabel,
        onTitleChange = { value ->
          sessionManager.recordUserInteraction()
          noteEditorViewModel.updateTitle(value, originRepo, originSession)
        },
        onBodyChange = { value ->
          sessionManager.recordUserInteraction()
          noteEditorViewModel.updateBody(value, originRepo, originSession)
        },
        onSaveClick = {
          noteEditorViewModel.saveNote(
            repository = originRepo,
            session = originSession,
            onSaved = {
              sessionManager.currentBinding()?.let { current ->
                dashboardViewModel.loadItems(current.repository, current.session)
              }
            },
          )
        },
        onRetryAutosave = {
          noteEditorViewModel.retryAutosave(originRepo, originSession)
        },
        onBackClick = {
          noteEditorViewModel.requestBack(originRepo, originSession) {
            leaveNoteEditor()
          }
        },
        onSaveAndLeave = {
          noteEditorViewModel.saveNote(
            repository = originRepo,
            session = originSession,
            onSaved = { leaveNoteEditor() },
          )
        },
        onDiscardAndLeave = {
          noteEditorViewModel.discardAndLeave { leaveNoteEditor() }
        },
        onDismissUnsavedDialog = noteEditorViewModel::dismissUnsavedDialog,
        onRequestRestoreOpenedVersion = noteEditorViewModel::requestRestoreOpenedVersion,
        onConfirmRestoreOpenedVersion = {
          noteEditorViewModel.confirmRestoreOpenedVersion(originRepo, originSession)
        },
        onDismissRestoreVersionDialog = noteEditorViewModel::dismissRestoreVersionDialog,
        onKeepPreviousVersionAndLeave = {
          noteEditorViewModel.keepPreviousVersionAndLeave { leaveNoteEditor() }
        },
        onSaveEmptyNoteAndLeave = {
          noteEditorViewModel.saveEmptyNoteAndLeave(originRepo, originSession) { leaveNoteEditor() }
        },
        onKeepPreviousVersionAndStay = {
          noteEditorViewModel.keepPreviousVersionAndStay()
        },
        onSaveEmptyNoteAndStay = {
          noteEditorViewModel.saveEmptyNoteAndStay(
            repository = originRepo,
            session = originSession,
            onSaved = {
              sessionManager.currentBinding()?.let { current ->
                dashboardViewModel.loadItems(current.repository, current.session)
              }
            },
          )
        },
        onDeleteNoteAndLeave = {
          noteEditorViewModel.deleteNoteAndLeave(originRepo, originSession) { leaveNoteEditor() }
        },
        onDismissEmptyExistingNoteDialog = noteEditorViewModel::dismissEmptyExistingNoteDialog,
        onRetrySaveAndLeave = {
          noteEditorViewModel.retrySaveAndLeave(originRepo, originSession) { leaveNoteEditor() }
        },
        onDismissLeaveFailedDialog = noteEditorViewModel::dismissLeaveFailedDialog,
        onLockVault = { lockVault() },
        onRequestExport = {
          noteEditorViewModel.requestExport(originRepo, originSession)
        },
        onRequestShare = { shareNote(ShareOutput.File) },
        onRequestPrint = { shareNote(ShareOutput.Print) },
        onRequestPasswordPdf = { askPdfPassword = true },
        onContinueExportWarning = noteEditorViewModel::proceedToExportReauth,
        onExportPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          noteEditorViewModel.updateExportPassphrase(value)
        },
        onToggleExportPassphraseVisibility = noteEditorViewModel::toggleExportPassphraseVisibility,
        onSubmitExportReauth = {
          noteEditorViewModel.verifyPassphraseForExport(
            originRepo,
            sessionHolder.backoffTrackerFor(originRepo),
          ) { item ->
            launchExportPicker(ExportTarget.NOTE_EDITOR, item)
          }
        },
        onDismissExportDialog = noteEditorViewModel::dismissExportDialog,
      )
    }

    composable(AegisRoute.ROUTE_BACKUP_RECOVERY) {
      val binding = sessionManager.currentBinding()
      if (!sessionState.isUnlocked || binding == null) return@composable
      val activeLabel = vaultLabelForMode(binding.session.securityMode)
      val uiState by backupRecoveryViewModel.uiState.collectAsStateWithLifecycle()

      LaunchedEffect(binding.session, binding.repository) {
        backupRecoveryViewModel.loadLastTestRestoreDate(binding.repository, binding.session)
      }

      val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
      ) { result ->
        val pickerResult = sessionManager.endSystemFilePickerExceptionWithContext()
        val uri = result.data?.data
        val originSession = pickerResult.session
        val originRepo = pickerResult.repository
        if (
          result.resultCode == Activity.RESULT_OK &&
          uri != null &&
          pickerResult.stillMatchesActiveSession &&
          originSession != null &&
          originRepo != null &&
          originRepo.verifySessionMatchesRepository(originSession) == null
        ) {
          backupRecoveryViewModel.startBackup(
            uri = uri,
            contentResolver = context.contentResolver,
            repository = originRepo,
            session = originSession,
            sessionManager = sessionManager,
          )
        }
      }

      val testRestorePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
      ) { uri ->
        val pickerResult = sessionManager.endSystemFilePickerExceptionWithContext()
        if (uri != null && pickerResult.stillMatchesActiveSession) {
          backupRecoveryViewModel.onTestRestoreFilePicked(uri)
        }
      }

      fun launchCreateBackupPicker() {
        val current = sessionManager.currentBinding() ?: return
        if (!current.session.isActive) return
        val datePart = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
          addCategory(Intent.CATEGORY_OPENABLE)
          type = VaultConstants.BACKUP_MIME_TYPE
          putExtra(
            Intent.EXTRA_TITLE,
            VaultBackupManager.suggestedBackupFileName(current.session.securityMode, datePart),
          )
        }
        sessionManager.beginSystemFilePickerException(
          pickerKind = SystemPickerKind.BACKUP,
          session = current.session,
          repository = current.repository,
        )
        try {
          createBackupLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
          sessionManager.endSystemFilePickerExceptionWithContext()
          backupRecoveryViewModel.onBackupPickerUnavailable()
        } catch (_: SecurityException) {
          sessionManager.endSystemFilePickerExceptionWithContext()
          backupRecoveryViewModel.onBackupPickerUnavailable()
        }
      }

      fun launchTestRestorePicker() {
        val current = sessionManager.currentBinding() ?: return
        if (!current.session.isActive) return
        sessionManager.beginSystemFilePickerException(
          pickerKind = SystemPickerKind.BACKUP,
          session = current.session,
          repository = current.repository,
        )
        try {
          testRestorePickerLauncher.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
          sessionManager.endSystemFilePickerExceptionWithContext()
          backupRecoveryViewModel.onBackupPickerUnavailable()
        } catch (_: SecurityException) {
          sessionManager.endSystemFilePickerExceptionWithContext()
          backupRecoveryViewModel.onBackupPickerUnavailable()
        }
      }

      val splitState by splitRecoveryViewModel.uiState.collectAsStateWithLifecycle()
      BackupRecoveryScreen(
        uiState = uiState,
        splitRecovery = {
          SplitRecoveryCard(
            state = splitState,
            onOpen = {
              sessionManager.recordUserInteraction()
              splitRecoveryViewModel.open()
            },
            onInput = { value ->
              sessionManager.recordUserInteraction()
              splitRecoveryViewModel.updateInput(value)
            },
            onSplit = { withBinding(splitRecoveryViewModel::split) },
            onShowPart = { index ->
              sessionManager.recordUserInteraction()
              splitRecoveryViewModel.showPart(index)
            },
            onClose = splitRecoveryViewModel::close,
          )
        },
        vaultLabel = activeLabel,
        onNavigateBack = { navController.popBackStack() },
        onLockVault = { lockVault() },
        onCreateBackupClick = { launchCreateBackupPicker() },
        onCancelBackupClick = backupRecoveryViewModel::cancelBackup,
        onBackupHealthyItems = {
          sessionManager.currentBinding()?.let { current ->
            backupRecoveryViewModel.backupHealthyItems(current.repository, current.session, sessionManager)
          }
        },
        onDismissDamagedBackup = backupRecoveryViewModel::dismissDamagedBackup,
        onCheckHealthClick = {
          sessionManager.currentBinding()?.let { current ->
            backupRecoveryViewModel.checkHealth(current.repository, current.session, sessionManager)
          }
        },
        onTestRestoreClick = { launchTestRestorePicker() },
        onTestRecoveryInputChange = { value ->
          sessionManager.recordUserInteraction()
          backupRecoveryViewModel.updateTestRecoveryInput(value)
        },
        onToggleShowTestRecovery = backupRecoveryViewModel::toggleShowTestRecoveryInput,
        onSubmitTestRestore = {
          sessionManager.currentBinding()?.let { current ->
            backupRecoveryViewModel.runTestRestore(
              contentResolver = context.contentResolver,
              repository = current.repository,
              session = current.session,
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
          sessionManager.currentBinding()?.let { current ->
            backupRecoveryViewModel.submitRotateReauth(
              current.repository,
              current.session,
              sessionHolder.backoffTrackerFor(current.repository),
            )
          }
        },
        onProceedToRotateVerify = backupRecoveryViewModel::proceedToRotateVerify,
        onReturnToRotateDisplay = backupRecoveryViewModel::returnToRotateDisplay,
        onRotateChallengeChange = { idx, value ->
          sessionManager.recordUserInteraction()
          backupRecoveryViewModel.updateRotateChallengeInput(idx, value)
        },
        onVerifyRotateAndFinish = {
          sessionManager.currentBinding()?.let { current ->
            backupRecoveryViewModel.verifyRotateAndFinish(current.repository, current.session)
          }
        },
        onDismissRotateDialog = backupRecoveryViewModel::dismissRotateDialog,
      )
    }

    composable(AegisRoute.ROUTE_SECURITY_SETTINGS) {
      val binding = sessionManager.currentBinding()
      if (!sessionState.isUnlocked || binding == null) return@composable
      val activeLabel = vaultLabelForMode(binding.session.securityMode)
      val uiState by securitySettingsViewModel.uiState.collectAsStateWithLifecycle()
      val settingsBackupManager = remember { VaultBackupManager() }
      LaunchedEffect(context, binding.repository, sessionHolder.appPreferences, binding.session) {
        securitySettingsViewModel.syncPreferencesAndBiometricState(
          context = context,
          repository = binding.repository,
          autosaveEnabled = sessionHolder.appPreferences.isNoteAutosaveEnabled(),
          session = binding.session,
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
        vaultLabel = activeLabel,
        showSwitchVault = registrySnapshot.existingVaults.size > 1,
        showAddAnotherVault = registrySnapshot.canAddAnotherVault,
        onNavigateBack = { navController.popBackStack() },
        onSelectAutoLockTimeout = { timeout ->
          sessionManager.setAutoLockTimeout(timeout)
          sessionHolder.appPreferences.setAutoLockTimeout(timeout)
        },
        onToggleBiometric = { enable ->
          if (enable) {
            securitySettingsViewModel.openEnableBiometricDialog()
          } else {
            val current = sessionManager.currentBinding() ?: return@SecuritySettingsScreen
            securitySettingsViewModel.disableBiometric(current.repository)
          }
        },
        onBiometricPassphraseChange = { value ->
          sessionManager.recordUserInteraction()
          securitySettingsViewModel.updateBiometricPassphraseInput(value)
        },
        onToggleShowBiometricPassphrase = securitySettingsViewModel::toggleShowBiometricPassphrase,
        onSubmitEnableBiometric = {
          sessionManager.currentBinding()?.let { current ->
            securitySettingsViewModel.submitEnableBiometric(
              context,
              current.repository,
              current.session,
              sessionHolder.backoffTrackerFor(current.repository),
            )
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
        onSwitchVaultClick = { switchToVaultSlot(null) },
        onAddAnotherVaultClick = {
          // Record intended destination BEFORE locking so lockEvents navigates once.
          lockVault(isManual = true, postLockRoute = AegisRoute.ROUTE_ADD_VAULT_CHOICE)
        },
        onOpenDebugSelfTest = {
          if (ROUTE_DEBUG_SELF_TEST.isNotEmpty()) {
            navController.navigate(ROUTE_DEBUG_SELF_TEST) {
              launchSingleTop = true
            }
          }
        },
        onLockVault = { lockVault() },
        fortressControls = if (binding.session.securityMode == SecurityMode.HARDWARE_BOUND) {
          {
            val hidden by sessionHolder.isFortressHidingEnabled.collectAsStateWithLifecycle()
            HiddenFortressSection(
              isHidden = hidden,
              canHide = registrySnapshot.hasStandardVault(),
              onUserInput = sessionManager::recordUserInteraction,
              onSetPin = { pin, onResult ->
                appScope.launch {
                  val chars = pin?.toCharArray()
                  val saved = withContext(Dispatchers.Default) { sessionHolder.setFortressHiding(chars) }
                  chars?.fill('\u0000')
                  onResult(saved)
                }
              },
            )
          }
        } else {
          {
            var snapEnabled by remember(binding.repository) { mutableStateOf(false) }
            LaunchedEffect(binding.repository) {
              snapEnabled = withContext(Dispatchers.IO) { binding.repository.snapInbox.isEnabled() }
            }
            SnapSettingsSection(
              isEnabled = snapEnabled,
              onSetEnabled = { wanted, onResult ->
                withBinding { current ->
                  snapViewModel.setEnabled(current, wanted) { changed ->
                    if (changed) snapEnabled = wanted
                    onResult(changed)
                  }
                }
              },
            )
          }
        },
      )
    }

    composable(AegisRoute.ROUTE_SNAP) {
      val snapState by snapViewModel.uiState.collectAsStateWithLifecycle()
      val slot = selectedSlot ?: registrySnapshot.existingVaults.firstOrNull()?.slot
      SnapScreen(
        uiState = snapState,
        onCaptureStarted = snapViewModel::onCaptureStarted,
        onCaptured = { jpeg, rotation ->
          if (slot != null) {
            snapViewModel.onCaptured(vaultRegistry.repositoryFor(slot), jpeg, rotation)
          } else {
            jpeg.fill(0)
            snapViewModel.onCaptureFailed()
          }
        },
        onCaptureFailed = snapViewModel::onCaptureFailed,
        onNavigateBack = {
          if (navController.currentDestination?.route == AegisRoute.ROUTE_SNAP) navController.popBackStack()
        },
      )
    }

    registerDebugDestinations(
      navController = navController,
      onLockVault = { lockVault() },
      canRenderProtectedContent = { sessionState.isUnlocked && sessionManager.currentBinding() != null },
    )
  }

  if (sessionState.isUnlocked) {
    OrganizerDialogsHost(
      state = organizerState,
      vaultLabel = vaultLabelForMode(sessionState.activeVaultSecurityMode),
      otherVaultLabel = otherVaultLabel,
      callbacks = OrganizerDialogCallbacks(
        onDismiss = organizerViewModel::dismissDialog,
        onInput = { value ->
          sessionManager.recordUserInteraction()
          organizerViewModel.updateInput(value)
        },
        onToggleVisible = organizerViewModel::toggleShowPassphrase,
        onOpenDialog = organizerViewModel::openDialog,
        onCreateFolder = { ids -> withBinding { organizerViewModel.createFolder(it, ids, ::reloadItems) } },
        onRenameFolder = { name -> withBinding { organizerViewModel.renameFolder(it, name, ::reloadItems) } },
        onDeleteFolder = { name -> withBinding { organizerViewModel.deleteFolder(it, name, ::reloadItems) } },
        onMoveToFolder = { ids, folder ->
          withBinding { organizerViewModel.moveToFolder(it, ids, folder, ::reloadItems) }
        },
        onTrash = { ids -> withBinding { organizerViewModel.moveToTrash(it, ids, ::reloadItems) } },
        onDeleteForever = { ids -> withBinding { organizerViewModel.deleteForever(it, ids, ::reloadItems) } },
        onEmptyTrash = { withBinding { organizerViewModel.emptyTrash(it, ::reloadItems) } },
        onMoveToVault = { ids ->
          if (otherVault != null && otherVaultLabel != null) {
            withBinding { binding ->
              organizerViewModel.moveToVault(
                binding = binding,
                ids = ids,
                target = vaultRegistry.repositoryFor(otherVault.slot),
                targetTracker = sessionHolder.backoffTrackerFor(otherVault.slot),
                targetLabel = otherVaultLabel,
                onProgress = sessionManager::recordUserInteraction,
                onChanged = ::reloadItems,
              )
            }
          }
        },
        onExport = { ids ->
          withBinding { binding ->
            val slot = VaultSlot.fromDirName(binding.repository.slotId) ?: return@withBinding
            organizerViewModel.authorizeExport(binding, ids, sessionHolder.backoffTrackerFor(slot)) {
              sessionManager.beginSystemFilePickerException(
                pickerKind = SystemPickerKind.EXPORT,
                session = binding.session,
                repository = binding.repository,
              )
              try {
                exportFolderLauncher.launch(null)
              } catch (_: ActivityNotFoundException) {
                sessionManager.endSystemFilePickerExceptionWithContext()
                organizerViewModel.cancelAuthorizedExport()
                dashboardViewModel.showPickerUnavailableError()
              }
            }
          }
        },
      ),
    )
  }

  sessionState.autoLockSecondsLeft?.let { seconds ->
    AutoLockWarningDialog(
      secondsLeft = seconds,
      onStay = sessionManager::recordUserInteraction,
      onLockNow = { lockVault() },
    )
  }

  val incomingShareDropped by sessionHolder.incomingShareDropped.collectAsStateWithLifecycle()
  LaunchedEffect(incomingShareDropped) {
    if (incomingShareDropped) {
      Toast.makeText(context, R.string.incoming_dropped, Toast.LENGTH_LONG).show()
      sessionHolder.onIncomingShareDropShown()
    }
  }

  // While one item is being shown, this waits until the vault has locked.
  incomingShare?.takeIf { !sessionHolder.isShowingOneItem }?.let { share ->
    val mode = sessionState.activeVaultSecurityMode
    if (sessionState.isUnlocked && !sessionState.requireNewPassphrase && mode != null) {
      IncomingShareDialog(
        share = share,
        vaultLabel = vaultLabelForMode(mode),
        onDismiss = sessionHolder::clearIncomingShare,
        onSave = {
          withBinding { binding ->
            sessionHolder.clearIncomingShare()
            if (share.text != null) {
              organizerViewModel.saveSharedText(binding, share.title.orEmpty(), share.text, ::reloadItems)
            } else {
              dashboardViewModel.startImport(
                uris = share.uris,
                contentResolver = context.contentResolver,
                vaultRepository = binding.repository,
                session = binding.session,
              )
            }
          }
        },
      )
    }
  }

  LaunchedEffect(shareUiState.printReady) {
    if (shareUiState.printReady) {
      val content = shareFlowViewModel.takePrintContent()
      if (content != null && !VaultPrinter.print(context, content)) shareFlowViewModel.showPrintFailed()
    }
  }
  ShareDialogsHost(
    shareState = shareUiState,
    onContinueFromWarning = {
      sessionManager.recordUserInteraction()
      shareFlowViewModel.proceedToReauth()
    },
    onPassphraseChange = { value ->
      sessionManager.recordUserInteraction()
      shareFlowViewModel.updatePassphrase(value)
    },
    onTogglePassphraseVisibility = shareFlowViewModel::togglePassphraseVisibility,
    onSubmitPassphrase = {
      val authority = ShareGrantStore.providerAuthority(context)
      shareFlowViewModel.verifyPassphraseAndShare(
        authority = authority,
        context = context,
      ) { grant ->
        val uri = grant.uri ?: return@verifyPassphraseAndShare
        if (!ShareIntentLauncher.launchShareChooser(context, uri, grant.mimeType)) {
          shareFlowViewModel.showLaunchFailed()
        }
      }
    },
    onUseFingerprint = {
      val authority = ShareGrantStore.providerAuthority(context)
      shareFlowViewModel.startBiometricConfirmation(
        context = context,
        authority = authority,
      ) { grant ->
        val uri = grant.uri ?: return@startBiometricConfirmation
        if (!ShareIntentLauncher.launchShareChooser(context, uri, grant.mimeType)) {
          shareFlowViewModel.showLaunchFailed()
        }
      }
    },
    onDismiss = shareFlowViewModel::dismissDialog,
    onDismissStatusMessage = shareFlowViewModel::dismissStatusMessage,
  )
}
