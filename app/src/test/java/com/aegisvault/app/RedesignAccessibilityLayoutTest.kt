package com.aegisvault.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import com.aegisvault.app.crypto.SecurityMode
import com.aegisvault.app.ui.model.VaultCategory
import com.aegisvault.app.ui.screens.AddVaultChoiceScreen
import com.aegisvault.app.ui.screens.BackupRecoveryScreen
import com.aegisvault.app.ui.screens.CategoryScreen
import com.aegisvault.app.ui.screens.CreateVaultScreen
import com.aegisvault.app.ui.screens.ItemViewerScreen
import com.aegisvault.app.ui.screens.NoteEditorScreen
import com.aegisvault.app.ui.screens.PassphraseUpdateScreen
import com.aegisvault.app.ui.screens.RestoreVaultScreen
import com.aegisvault.app.ui.screens.SecuritySettingsScreen
import com.aegisvault.app.ui.screens.UnlockScreen
import com.aegisvault.app.ui.screens.VaultChooserScreen
import com.aegisvault.app.ui.screens.VaultDashboardScreen
import com.aegisvault.app.ui.screens.WelcomeScreen
import com.aegisvault.app.ui.theme.AegisVaultTheme
import com.aegisvault.app.ui.viewmodel.BackupRecoveryUiState
import com.aegisvault.app.ui.viewmodel.CreateVaultUiState
import com.aegisvault.app.ui.viewmodel.DashboardContentState
import com.aegisvault.app.ui.viewmodel.ItemViewerUiState
import com.aegisvault.app.ui.viewmodel.NoteEditorUiState
import com.aegisvault.app.ui.viewmodel.PassphraseUpdateUiState
import com.aegisvault.app.ui.viewmodel.RestoreVaultUiState
import com.aegisvault.app.ui.viewmodel.SecuritySettingsUiState
import com.aegisvault.app.ui.viewmodel.UnlockUiState
import com.aegisvault.app.ui.viewmodel.VaultDashboardUiState
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.VaultItemIntegrity
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import com.aegisvault.app.vault.VaultRegistrySnapshot
import com.aegisvault.app.vault.VaultSlot
import com.aegisvault.app.vault.VaultSlotInfo
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w320dp-h640dp-mdpi")
class RedesignAccessibilityLayoutTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private var observedDensity = 1f

  private fun setLargeFontContent(content: @Composable () -> Unit) {
    composeTestRule.setContent {
      val baseDensity = LocalDensity.current
      observedDensity = baseDensity.density
      CompositionLocalProvider(
        LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
      ) {
        AegisVaultTheme(darkTheme = true) {
          content()
        }
      }
    }
    composeTestRule.waitForIdle()
  }

  private fun assertScrollableMainButton(tag: String, minHeightDp: Float = 48f) {
    val node = composeTestRule.onNodeWithTag(tag)
    node.performScrollTo()
    composeTestRule.waitForIdle()
    node.assertIsDisplayed()
    val heightDp = node.fetchSemanticsNode().size.height / observedDensity
    assertTrue(
      "Expected $tag height >= ${minHeightDp}dp at 320dp/fontScale=2.0, got ${heightDp}dp",
      heightDp >= minHeightDp,
    )
  }

  @Test
  fun welcomeScreenMainButtonReachableAt320dpFont2x() {
    setLargeFontContent {
      WelcomeScreen(
        onCreateVaultClick = {},
        onUnlockClick = {},
        onRestoreBackupClick = {},
      )
    }
    assertScrollableMainButton("welcome_create_vault_button")
  }

  @Test
  fun unlockScreenStandardShowsFingerprintAndMainButtonReachable() {
    setLargeFontContent {
      UnlockScreen(
        uiState = UnlockUiState(
          vaultSecurityMode = SecurityMode.STANDARD,
          canUseBiometric = true,
          passphraseReminderDue = false,
        ),
        showSwitchVault = true,
        showAddAnotherVault = true,
        onNavigateBack = {},
        onInputChange = {},
        onToggleShowInput = {},
        onSwitchMode = {},
        onUnlockClick = {},
        onGoToCreateVault = {},
      )
    }
    assertScrollableMainButton("unlock_submit_button")
    assertScrollableMainButton("unlock_fingerprint_button", minHeightDp = 48f)
  }

  @Test
  fun unlockScreenFortressHidesFingerprintAndMainButtonReachable() {
    setLargeFontContent {
      UnlockScreen(
        uiState = UnlockUiState(
          vaultSecurityMode = SecurityMode.HARDWARE_BOUND,
          canUseBiometric = true,
          passphraseReminderDue = false,
        ),
        onNavigateBack = {},
        onInputChange = {},
        onToggleShowInput = {},
        onSwitchMode = {},
        onUnlockClick = {},
        onGoToCreateVault = {},
      )
    }
    assertScrollableMainButton("unlock_submit_button")
    composeTestRule.onNodeWithTag("unlock_fingerprint_button").assertDoesNotExist()
  }

  @Test
  fun vaultChooserScreenMainButtonReachableAt320dpFont2x() {
    val snapshot = VaultRegistrySnapshot(
      isLoaded = true,
      slots = listOf(
        VaultSlotInfo.Valid(
          slot = VaultSlot.SLOT_1,
          securityMode = SecurityMode.STANDARD,
          vaultId = ByteArray(16) { 1 },
        ),
        VaultSlotInfo.Empty(slot = VaultSlot.SLOT_2),
      ),
    )
    setLargeFontContent {
      VaultChooserScreen(
        snapshot = snapshot,
        onSelectVault = {},
        onAddAnotherVault = {},
        onRestoreBackup = {},
      )
    }
    assertScrollableMainButton("chooser_add_another_vault_button")
  }

  @Test
  fun addVaultChoiceScreenCreateOptionReachableAt320dpFont2x() {
    setLargeFontContent {
      AddVaultChoiceScreen(
        onNavigateBack = {},
        onCreateNewVault = {},
        onRestoreFromBackup = {},
      )
    }
    assertScrollableMainButton("add_vault_choice_create")
  }

  @Test
  fun createVaultScreenMainButtonReachableAt320dpFont2x() {
    setLargeFontContent {
      CreateVaultScreen(
        uiState = CreateVaultUiState(),
        onNavigateBack = {},
        onPassphraseChange = {},
        onConfirmPassphraseChange = {},
        onToggleShowPassphrase = {},
        onSubmitCreateVault = {},
        onGoToUnlock = {},
        onProceedToVerification = {},
        onReturnToRecoveryDisplay = {},
        onChallengeInputChange = { _, _ -> },
        onVerifyRecoveryAndFinish = {},
      )
    }
    assertScrollableMainButton("create_vault_submit_button")
  }

  @Test
  fun restoreVaultScreenMainButtonReachableAt320dpFont2x() {
    setLargeFontContent {
      RestoreVaultScreen(
        uiState = RestoreVaultUiState(),
        onNavigateBack = {},
        onPickBackupFile = {},
        onRecoveryCodeChange = {},
        onToggleShowRecoveryCode = {},
        onInspectBackup = {},
        onProceedToPassphrase = {},
        onBackToStep = {},
        onNewPassphraseChange = {},
        onConfirmPassphraseChange = {},
        onToggleShowPassphrase = {},
        onStartRestore = {},
        onGoToUnlock = {},
      )
    }
    assertScrollableMainButton("restore_pick_file_button")
  }

  @Test
  fun dashboardScreenShowsVaultCardSummaryAndTilesAt320dpFont2x() {
    val sampleItems = listOf(
      DashboardVaultItem(
        metadata = VaultItemMetadata(
          objectId = ByteArray(16) { 0x11 },
          wrappedDek = ByteArray(32),
          name = "Passport.pdf",
          type = VaultItemType.DOCUMENT,
          mimeType = "application/pdf",
          plaintextSizeBytes = 2048L,
          createdAtEpochMs = 1_700_000_000_000L,
          updatedAtEpochMs = 1_700_000_000_000L,
          ciphertextLengthBytes = 2100L,
        ),
        integrity = VaultItemIntegrity.OK,
      ),
      DashboardVaultItem(
        metadata = VaultItemMetadata(
          objectId = ByteArray(16) { 0x22 },
          wrappedDek = ByteArray(32),
          name = "Receipt.jpg",
          type = VaultItemType.IMAGE,
          mimeType = "image/jpeg",
          plaintextSizeBytes = 1024L,
          createdAtEpochMs = 1_700_000_100_000L,
          updatedAtEpochMs = 1_700_000_100_000L,
          ciphertextLengthBytes = 1080L,
        ),
        integrity = VaultItemIntegrity.OK,
      ),
    )

    setLargeFontContent {
      VaultDashboardScreen(
        uiState = VaultDashboardUiState(
          contentState = DashboardContentState.Ready(sampleItems),
        ),
        vaultLabel = "Fortress",
        onSearchQueryChange = {},
        onClearSearch = {},
        onOpenCategory = {},
        onRetryLoad = {},
        onDismissBannerError = {},
        onRequestRename = {},
        onRenameInputChange = {},
        onConfirmRename = {},
        onDismissRename = {},
        onRequestDelete = {},
        onConfirmDelete = {},
        onDismissDelete = {},
        onDamagedItemClick = {},
        onDismissDamagedDialog = {},
        onOpenItem = {},
        onOpenBackupRecovery = {},
        onOpenSettings = {},
        onLockVault = {},
      )
    }

    composeTestRule.onNodeWithTag("dashboard_vault_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("dashboard_summary_line").assertIsDisplayed()
    composeTestRule.onNodeWithTag("dashboard_search_input").assertIsDisplayed()

    val list = composeTestRule.onNodeWithTag("dashboard_items_list")
    list.performScrollToNode(hasTestTag("home_category_tile_notes"))
    composeTestRule.onNodeWithTag("home_category_tile_notes").assertIsDisplayed()
    list.performScrollToNode(hasTestTag("home_category_tile_images"))
    composeTestRule.onNodeWithTag("home_category_tile_images").assertIsDisplayed()
    list.performScrollToNode(hasTestTag("home_category_tile_documents"))
    composeTestRule.onNodeWithTag("home_category_tile_documents").assertIsDisplayed()
  }

  @Test
  fun dashboardSearchResultsAccessibleAt320dpFont2x() {
    val sampleItems = listOf(
      DashboardVaultItem(
        metadata = VaultItemMetadata(
          objectId = ByteArray(16) { 0x11 },
          wrappedDek = ByteArray(32),
          name = "Passport.pdf",
          type = VaultItemType.DOCUMENT,
          mimeType = "application/pdf",
          plaintextSizeBytes = 2048L,
          createdAtEpochMs = 1_700_000_000_000L,
          updatedAtEpochMs = 1_700_000_000_000L,
          ciphertextLengthBytes = 2100L,
        ),
        integrity = VaultItemIntegrity.OK,
      ),
    )

    setLargeFontContent {
      VaultDashboardScreen(
        uiState = VaultDashboardUiState(
          searchQuery = "pass",
          contentState = DashboardContentState.Ready(sampleItems),
        ),
        vaultLabel = "Everyday vault",
        onSearchQueryChange = {},
        onClearSearch = {},
        onOpenCategory = {},
        onRetryLoad = {},
        onDismissBannerError = {},
        onRequestRename = {},
        onRenameInputChange = {},
        onConfirmRename = {},
        onDismissRename = {},
        onRequestDelete = {},
        onConfirmDelete = {},
        onDismissDelete = {},
        onDamagedItemClick = {},
        onDismissDamagedDialog = {},
        onOpenItem = {},
        onOpenBackupRecovery = {},
        onOpenSettings = {},
        onLockVault = {},
      )
    }

    composeTestRule.onNodeWithTag("dashboard_search_clear_button").assertIsDisplayed()
    val list = composeTestRule.onNodeWithTag("dashboard_items_list")
    val targetTag = "vault_item_card_${sampleItems.first().id}"
    list.performScrollToNode(hasTestTag(targetTag))
    composeTestRule.onNodeWithTag(targetTag).assertIsDisplayed()
  }

  @Test
  fun categoryScreenControlsAccessibleAt320dpFont2x() {
    val sampleDoc = DashboardVaultItem(
      metadata = VaultItemMetadata(
        objectId = ByteArray(16) { 0x33 },
        wrappedDek = ByteArray(32),
        name = "Contract.pdf",
        type = VaultItemType.DOCUMENT,
        mimeType = "application/pdf",
        plaintextSizeBytes = 4096L,
        createdAtEpochMs = 1_700_000_000_000L,
        updatedAtEpochMs = 1_700_000_000_000L,
        ciphertextLengthBytes = 4200L,
      ),
      integrity = VaultItemIntegrity.OK,
    )

    setLargeFontContent {
      CategoryScreen(
        category = VaultCategory.DOCUMENTS,
        uiState = VaultDashboardUiState(
          contentState = DashboardContentState.Ready(listOf(sampleDoc)),
        ),
        onNavigateBack = {},
        onSelectSortOrder = {},
        onAddClick = {},
        onCancelImport = {},
        onDismissImportSummary = {},
        onRetryLoad = {},
        onDismissBannerError = {},
        onRequestRename = {},
        onRenameInputChange = {},
        onConfirmRename = {},
        onDismissRename = {},
        onRequestDelete = {},
        onConfirmDelete = {},
        onDismissDelete = {},
        onDamagedItemClick = {},
        onDismissDamagedDialog = {},
        onOpenItem = {},
        onLockVault = {},
      )
    }

    composeTestRule.onNodeWithTag("top_bar_back_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("category_sort_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("top_bar_lock_button").assertIsDisplayed()
    val fab = composeTestRule.onNodeWithTag("category_add_fab")
    fab.assertIsDisplayed()
    val fabHeightDp = fab.fetchSemanticsNode().size.height / observedDensity
    assertTrue("Expected category FAB height >= 56dp, got ${fabHeightDp}dp", fabHeightDp >= 56f)
    composeTestRule.onNodeWithTag("vault_item_card_${sampleDoc.id}").assertIsDisplayed()
  }

  @Test
  fun itemViewerScreenMainButtonReachableAt320dpFont2x() {
    setLargeFontContent {
      ItemViewerScreen(
        uiState = ItemViewerUiState(),
        onNavigateBack = {},
        onLockVault = {},
        onSelectPdfPage = {},
        onEditNoteClick = {},
        onRequestExport = {},
        onContinueExportWarning = {},
        onExportPassphraseChange = {},
        onToggleExportPassphraseVisibility = {},
        onSubmitExportReauth = {},
        onDismissExportDialog = {},
        onDismissExportStatus = {},
      )
    }
    assertScrollableMainButton("item_viewer_return_button")
  }

  @Test
  fun noteEditorScreenBodyAndAllTopBarButtonsAccessibleAt320dpFont2x() {
    val savedMeta = VaultItemMetadata(
      objectId = ByteArray(16) { 0x44 },
      wrappedDek = ByteArray(32),
      name = "My Note",
      type = VaultItemType.NOTE,
      mimeType = "text/plain",
      plaintextSizeBytes = 12L,
      createdAtEpochMs = 1_700_000_000_000L,
      updatedAtEpochMs = 1_700_000_000_000L,
      ciphertextLengthBytes = 80L,
    )
    setLargeFontContent {
      NoteEditorScreen(
        uiState = NoteEditorUiState(
          autosaveEnabled = true,
          savedMetadata = savedMeta,
          canRestoreOpenedVersion = true,
          title = "My Note",
          body = "Hello",
        ),
        onTitleChange = {},
        onBodyChange = {},
        onSaveClick = {},
        onRetryAutosave = {},
        onBackClick = {},
        onSaveAndLeave = {},
        onDiscardAndLeave = {},
        onDismissUnsavedDialog = {},
        onRequestRestoreOpenedVersion = {},
        onConfirmRestoreOpenedVersion = {},
        onDismissRestoreVersionDialog = {},
        onKeepPreviousVersionAndLeave = {},
        onSaveEmptyNoteAndLeave = {},
        onDeleteNoteAndLeave = {},
        onDismissEmptyExistingNoteDialog = {},
        onRetrySaveAndLeave = {},
        onDismissLeaveFailedDialog = {},
        onLockVault = {},
        onRequestExport = {},
        onContinueExportWarning = {},
        onExportPassphraseChange = {},
        onToggleExportPassphraseVisibility = {},
        onSubmitExportReauth = {},
        onDismissExportDialog = {},
      )
    }
    assertScrollableMainButton("note_editor_body_input", minHeightDp = 160f)

    val backBtn = composeTestRule.onNodeWithTag("top_bar_back_button")
    val menuBtn = composeTestRule.onNodeWithTag("note_editor_more_menu")
    val lockBtn = composeTestRule.onNodeWithTag("top_bar_lock_button")
    val saveBtn = composeTestRule.onNodeWithTag("note_editor_save_button")

    val maxRootWidthPx = 320f * observedDensity
    listOf(backBtn, menuBtn, lockBtn, saveBtn).forEach { btn ->
      btn.assertIsDisplayed()
      val node = btn.fetchSemanticsNode()
      val touch = node.touchBoundsInRoot
      val hDp = touch.height / observedDensity
      val wDp = touch.width / observedDensity
      assertTrue("Expected button touch target >= 48x48dp, got ${wDp}x${hDp}dp", wDp >= 48f && hDp >= 48f)
      assertTrue("Expected button right edge inside 320dp viewport, got ${node.boundsInRoot.right / observedDensity}dp", node.boundsInRoot.right <= maxRootWidthPx + 1f)
    }
    // Tick must be the last button in the bar (rightmost).
    val lockLeft = lockBtn.fetchSemanticsNode().boundsInRoot.left
    val saveLeft = saveBtn.fetchSemanticsNode().boundsInRoot.left
    assertTrue("Expected save tick to be after lock button (rightmost)", saveLeft > lockLeft)
  }

  @Test
  fun backupRecoveryScreenMainButtonReachableAt320dpFont2x() {
    setLargeFontContent {
      BackupRecoveryScreen(
        uiState = BackupRecoveryUiState(),
        onNavigateBack = {},
        onLockVault = {},
        onCreateBackupClick = {},
        onCancelBackupClick = {},
        onTestRestoreClick = {},
        onTestRecoveryInputChange = {},
        onToggleShowTestRecovery = {},
        onSubmitTestRestore = {},
        onDismissTestRestoreDialog = {},
        onRotateRecoveryClick = {},
        onRotatePassphraseChange = {},
        onToggleShowRotatePassphrase = {},
        onSubmitRotateReauth = {},
        onProceedToRotateVerify = {},
        onReturnToRotateDisplay = {},
        onRotateChallengeChange = { _, _ -> },
        onVerifyRotateAndFinish = {},
        onDismissRotateDialog = {},
      )
    }
    assertScrollableMainButton("backup_create_button")
  }

  @Test
  fun securitySettingsScreenMainButtonReachableAt320dpFont2x() {
    setLargeFontContent {
      SecuritySettingsScreen(
        uiState = SecuritySettingsUiState(isUnlocked = true),
        showSwitchVault = true,
        showAddAnotherVault = true,
        onNavigateBack = {},
        onSelectAutoLockTimeout = {},
        onToggleBiometric = {},
        onBiometricPassphraseChange = {},
        onToggleShowBiometricPassphrase = {},
        onSubmitEnableBiometric = {},
        onDismissEnableBiometric = {},
        onToggleNoteAutosave = {},
        onOpenChangePassphrase = {},
        onOpenBackupRecovery = {},
        onLockVault = {},
      )
    }
    assertScrollableMainButton("dashboard_switch_vault")
    assertScrollableMainButton("dashboard_add_another_vault")
    assertScrollableMainButton("settings_open_backup_row")
    assertScrollableMainButton("settings_lock_vault_button")
  }

  @Test
  fun passphraseUpdateScreenMainButtonReachableAt320dpFont2x() {
    setLargeFontContent {
      PassphraseUpdateScreen(
        isRecoveryReset = false,
        uiState = PassphraseUpdateUiState(),
        onNavigateBack = {},
        onLockVault = {},
        onCurrentPassphraseChange = {},
        onNewPassphraseChange = {},
        onConfirmPassphraseChange = {},
        onToggleShowPassphrase = {},
        onSubmit = {},
      )
    }
    assertScrollableMainButton("passphrase_update_submit_button")
  }
}
