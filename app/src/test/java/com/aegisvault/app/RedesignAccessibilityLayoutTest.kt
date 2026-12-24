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
import com.aegisvault.app.ui.screens.AddVaultChoiceScreen
import com.aegisvault.app.ui.screens.BackupRecoveryScreen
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
  fun dashboardScreenShowsVaultCardSummaryAndImportButtonAt320dpFont2x() {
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
        showSwitchVault = true,
        showAddAnotherVault = true,
        onSearchQueryChange = {},
        onClearSearch = {},
        onSelectCategory = {},
        onSelectSortOrder = {},
        onSetAddSheetOpen = {},
        onImportFilesClick = {},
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
        onNewNoteClick = {},
        onOpenItem = {},
        onOpenBackupRecovery = {},
        onOpenSecuritySettings = {},
        onLockVault = {},
      )
    }

    composeTestRule.onNodeWithTag("dashboard_vault_card").assertIsDisplayed()
    composeTestRule.onNodeWithTag("dashboard_summary_line").assertIsDisplayed()

    val list = composeTestRule.onNodeWithTag("dashboard_items_list")
    list.performScrollToNode(hasTestTag("dashboard_empty_import_button"))
    composeTestRule.waitForIdle()
    val importButton = composeTestRule.onNodeWithTag("dashboard_empty_import_button")
    importButton.assertIsDisplayed()
    val heightDp = importButton.fetchSemanticsNode().size.height / observedDensity
    assertTrue("Expected import button height >= 48dp, got ${heightDp}dp", heightDp >= 48f)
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
  fun noteEditorScreenBodyAndSaveButtonAccessibleAt320dpFont2x() {
    setLargeFontContent {
      NoteEditorScreen(
        uiState = NoteEditorUiState(autosaveEnabled = false),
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
    val saveButton = composeTestRule.onNodeWithTag("note_editor_save_button")
    saveButton.assertIsDisplayed()
    val saveHeightDp = saveButton.fetchSemanticsNode().size.height / observedDensity
    assertTrue("Expected save button height >= 48dp, got ${saveHeightDp}dp", saveHeightDp >= 48f)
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
