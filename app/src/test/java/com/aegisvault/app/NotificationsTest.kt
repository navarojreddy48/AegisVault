package com.aegisvault.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.aegisvault.app.ui.components.HomeNotices
import com.aegisvault.app.ui.screens.VaultDashboardScreen
import com.aegisvault.app.ui.theme.AegisVaultTheme
import com.aegisvault.app.ui.viewmodel.DashboardContentState
import com.aegisvault.app.ui.viewmodel.OrganizerMessage
import com.aegisvault.app.ui.viewmodel.OrganizerUiState
import com.aegisvault.app.ui.viewmodel.OrganizerViewModel
import com.aegisvault.app.ui.viewmodel.VaultDashboardUiState
import com.aegisvault.app.vault.BackupRecord
import com.aegisvault.app.vault.DashboardVaultItem
import com.aegisvault.app.vault.VaultItemIntegrity
import com.aegisvault.app.vault.VaultItemMetadata
import com.aegisvault.app.vault.VaultItemType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
class NotificationsTest {
  @get:Rule
  val compose = createAndroidComposeRule<ComponentActivity>()

  private val item = DashboardVaultItem(
    metadata = VaultItemMetadata(
      objectId = ByteArray(16) { 1 },
      wrappedDek = ByteArray(32),
      name = "a.txt",
      type = VaultItemType.DOCUMENT,
      mimeType = "text/plain",
      plaintextSizeBytes = 10L,
      createdAtEpochMs = 1L,
      updatedAtEpochMs = 1L,
      ciphertextLengthBytes = 20L,
    ),
    integrity = VaultItemIntegrity.OK,
  )
  private val fullBackup = BackupRecord(System.currentTimeMillis(), setOf(BackupRecord.markOf(item.metadata)))
  private val removed = OrganizerMessage(R.string.trash_restored)
  private val failed = OrganizerMessage(R.string.dashboard_action_failed, isError = true)

  @Test
  fun messagesAreKeptUntilDismissedAndCountUntilSeen() {
    val vm = OrganizerViewModel()
    vm.showMessage(removed)
    vm.showMessage(failed)
    vm.showMessage(removed)
    assertEquals(listOf(failed, removed), vm.uiState.value.notices)
    assertEquals(2, vm.uiState.value.unseenNotices)
    vm.markNoticesSeen()
    vm.showMessage(failed)
    assertEquals(listOf(removed, failed), vm.uiState.value.notices)
    assertEquals(1, vm.uiState.value.unseenNotices)
    // Closing it in a category also clears it from the bell.
    vm.dismissMessage()
    assertEquals(listOf(removed), vm.uiState.value.notices)
    assertEquals(0, vm.uiState.value.unseenNotices)
    vm.dismissNotice(5)
    vm.dismissNotice(0)
    assertTrue(vm.uiState.value.notices.isEmpty())
    repeat(30) { vm.showMessage(OrganizerMessage(R.string.trash_moved, listOf(it))) }
    assertEquals(OrganizerUiState.MAX_NOTICES, vm.uiState.value.notices.size)
    assertEquals(OrganizerUiState.MAX_NOTICES, vm.uiState.value.unseenNotices)
    vm.clearOnLock()
    assertEquals(OrganizerUiState(), vm.uiState.value)
  }

  @Test
  fun bellCountsWhatStillNeedsDoing() {
    assertEquals(0, HomeNotices().count)
    assertEquals(1, HomeNotices(items = listOf(item)).count)
    assertEquals(0, HomeNotices(items = listOf(item), backupRecord = fullBackup).count)
    assertEquals(
      6,
      HomeNotices(listOf(item), null, true, true, true, R.string.dashboard_action_failed, listOf(removed), 1).count,
    )
  }

  @Test
  fun homeShowsMessagesOnlyBehindTheBell() {
    var backupOpened = 0
    var sharing by mutableStateOf(true)
    compose.setContent {
      AegisVaultTheme {
        VaultDashboardScreen(
          uiState = VaultDashboardUiState(
            contentState = DashboardContentState.Ready(listOf(item)),
            transientBannerErrorRes = R.string.dashboard_action_failed,
          ),
          vaultLabel = "Blackbox",
          importLockedNotice = true,
          recoveryWithoutPassphraseNotice = true,
          shareGrantActive = sharing,
          onStopSharing = { sharing = false },
          organizer = OrganizerUiState(notices = listOf(removed), unseenNotices = 1),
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
          onOpenBackupRecovery = { backupOpened++ },
          onOpenSettings = {},
          onLockVault = {},
        )
      }
    }
    val texts = listOf(
      R.string.dashboard_action_failed, R.string.import_locked_while_picker_open,
      R.string.dashboard_recovery_backup_notice, R.string.trash_restored, R.string.backup_reminder_none,
    ).map(compose.activity::getString)
    texts.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    compose.onNodeWithTag("share_active_banner").assertDoesNotExist()
    compose.onNodeWithTag("top_bar_settings_button").assertIsDisplayed()
    compose.onNodeWithTag("top_bar_lock_button").assertIsDisplayed()

    compose.onNodeWithTag("top_bar_notifications_button").assertIsDisplayed().performClick()
    texts.forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
    compose.onNodeWithTag("share_stop_button").performScrollTo().performClick()
    compose.onNodeWithTag("share_active_banner").assertDoesNotExist()
    compose.onNodeWithTag("dashboard_backup_reminder").performScrollTo().performClick()
    assertEquals(1, backupOpened)
    compose.onNodeWithTag("notifications_dialog").assertDoesNotExist()
  }
}
